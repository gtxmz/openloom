package com.openloom.core.service.impl.id;

import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.ConfigKey;
import com.openloom.common.constant.LockKey;
import com.openloom.core.constant.JobName;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.cache.ILockService;
import com.openloom.common.utils.IdUtils;
import com.openloom.core.utils.ClusterUtils;
import com.openloom.core.utils.IpUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.scheduling.ScheduledAnno;
import org.noear.solon.scheduling.quartz.JobManager;
import org.noear.solon.scheduling.scheduled.manager.IJobManager;

/**
 * 集群模式机器ID分配：从缓存中抢占一个未占用的 workerId 并注入 {@link IdUtils}，同时登记续期定时任务
 * <p>单机模式不参与：{@link IdUtils} 在类加载时按配置的机器位起始值自行初始化。</p>
 * <p>一致性约定：缓存中登记的值是本节点唯一标识（IP#启动随机串），续期时按标识校验归属；
 * 续期发现键丢失/被其他节点占用或缓存异常时立即停止发号（宁可让调用方失败，也不能用同一 workerId 双写产生重复ID），
 * 并在分布式锁内重新抢占，抢占成功即恢复发号。</p>
 */
@XSlf4j
@Component
public class IdWorkerInitializer {
    /**
     * 机器ID占用的位数（8 位，0~255），与 IdUtils 的结构保持一致
     */
    private static final int WORKER_MAX = ~(-1 << 8);

    @Inject
    private ICacheService cacheService;
    @Inject
    private ILockService lockService;

    /**
     * 本节点的唯一标识：同一宿主机可能部署多个实例，仅用IP无法区分归属，故拼接启动期随机串
     */
    private final String nodeIdentity = String.join(",", IpUtils.getLocal()) + "#" + IdUtils.getSimpleUUID();

    /**
     * 本节点已分配的 workerId（未分配或已失主为 null），续期与释放都以它为准
     */
    private volatile Integer currentWorkerId = null;

    /**
     * 集群模式下抢占机器ID；失败直接抛出，避免带着空 workerId 对外提供 ID
     */
    @Init
    public void init() {
        ensureInitialized();
    }

    /**
     * 确保集群模式下已分配机器ID（幂等）：种子导入在 AppBeanLoadEndEvent 执行且早于所有 @Init，
     * 插入无显式ID的种子行时需要生成雪花ID，必须提前完成分配
     */
    public void ensureInitialized() {
        if (!ClusterUtils.isClusterMode() || currentWorkerId != null) {
            return;
        }
        synchronized (this) {
            if (currentWorkerId != null) {
                return;
            }
            //集群下获取本机的机器ID需要上锁操作，此时lockService对应的实现是分布式锁；
            //exists + store 非原子，用分布式锁串行化并在写入后回读校验归属，消除并发抢占窗口
            var claimed = lockService.tryLock(LockKey.WORK_ID, this::claimWorkerId);
            if (claimed == null) {
                throw new RuntimeException("获取机器ID失败");
            }
        }
    }

    /**
     * 在分布式锁内抢占一个空闲的 workerId：写入本节点标识后回读确认归属，成功则注入 IdUtils 并登记续期任务
     *
     * @return 抢占到的 workerId，无可用 ID 时返回 null
     */
    private Integer claimWorkerId() {
        //机器位段可配：默认为全段 0~255；两套环境（测试区/正式区）配置互不重叠的段，避免ID撞号
        int workerMin = cfgWorkerBound(ConfigKey.ID_WORKER_MIN, 0, "起始值");
        int workerMax = cfgWorkerBound(ConfigKey.ID_WORKER_MAX, WORKER_MAX, "结束值");
        if (workerMin > workerMax) {
            throw new RuntimeException(ConfigKey.ID_WORKER_MIN + "不能大于" + ConfigKey.ID_WORKER_MAX
                    + "（当前为" + workerMin + " > " + workerMax + "）");
        }
        for (int i = workerMin; i <= workerMax; i++) {
            String key = CacheKey.WORK_ID + i;
            if (cacheService.exists(key)) {
                continue;
            }
            cacheService.store(key, nodeIdentity, IdUtils.WORKER_ID_CACHE_MINUTE * 60);
            //回读校验：并发写入时可能已被其他节点覆盖，归属不一致则放弃该 workerId
            if (!nodeIdentity.equals(cacheService.getString(key))) {
                log.warn("==> 机器ID[{}]抢占时归属校验失败，已被其他节点占用，继续尝试下一个", i);
                continue;
            }
            IdUtils.setWorkerId(i);
            currentWorkerId = i;
            ensureRenewJob();
            return i;
        }
        return null;
    }

    /**
     * 登记机器ID续期任务（已存在则跳过）
     */
    private void ensureRenewJob() {
        IJobManager jobManager = JobManager.getInstance();
        if (jobManager.jobExists(JobName.UPDATE_WORK_ID_EXPIRED)) {
            return;
        }
        //续期间隔取占用TTL的五分之一（最少1分钟），留足调度延迟余量，避免续期前key已过期被其他节点抢走
        int intervalMinutes = Math.max(1, IdUtils.WORKER_ID_CACHE_MINUTE / 5);
        jobManager.jobAdd(JobName.UPDATE_WORK_ID_EXPIRED,
                new ScheduledAnno().cron("0 0/" + intervalMinutes + " * * * ? *"), _ -> renewWorkerId());
    }

    /**
     * 续期本机的机器ID：先校验缓存中的节点标识仍属于本节点，归属不变才续期；
     * 键丢失/被其他节点占用/缓存异常时立即停止发号并尝试重新抢占，避免同 workerId 双写产生重复ID
     */
    private void renewWorkerId() {
        var workerId = currentWorkerId;
        if (workerId == null) {
            //尚未分配（例如首次抢占失败），尝试直接抢占
            reclaimWorkerId(null);
            return;
        }
        String key = CacheKey.WORK_ID + workerId;
        String owner;
        try {
            owner = cacheService.getString(key);
        } catch (Throwable e) {
            //缓存故障期间无法确认归属：先停止发号，下一次续期窗口再确认（宁可失败也不产生重复ID）
            IdUtils.markWorkerIdUnavailable("机器ID[" + workerId + "]续期异常，已停止生成ID，等待下次续期确认");
            log.error("==> 机器ID续期异常，已停止发号，key[{}]，归属校验失败将触发告警", key, e);
            return;
        }
        if (nodeIdentity.equals(owner)) {
            try {
                cacheService.delay(key, IdUtils.WORKER_ID_CACHE_MINUTE * 60);
            } catch (Throwable e) {
                IdUtils.markWorkerIdUnavailable("机器ID[" + workerId + "]续期异常，已停止生成ID，等待下次续期确认");
                log.error("==> 机器ID续期失败，已停止发号，key[{}]", key, e);
                return;
            }
            if (!IdUtils.isWorkerIdAvailable()) {
                //此前因续期失败已停止发号，本次确认仍持有该ID，恢复发号
                IdUtils.setWorkerId(workerId);
                log.warn("==> 机器ID[{}]归属校验通过，恢复ID生成", workerId);
            }
            return;
        }
        //key丢失或被其他节点抢走：立即停止发号并告警，随后尝试重新抢占
        IdUtils.markWorkerIdUnavailable("机器ID[" + workerId + "]归属已变化(当前归属:" + owner + ")，已停止生成ID");
        log.error("==> [告警] 机器ID续期失败：key[{}]当前归属[{}]，本节点[{}]，已停止发号并尝试重新抢占，"
                + "若持续出现请人工检查缓存健康度", key, owner, nodeIdentity);
        reclaimWorkerId(key);
    }

    /**
     * 在分布式锁内重新抢占机器ID：原键已失主时重新确认归属，否则重新挑选空闲 workerId，成功后恢复发号
     *
     * @param lostKey 失主的机器ID缓存键，可为 null（仅重新挑选）
     */
    private void reclaimWorkerId(String lostKey) {
        try {
            var claimed = lockService.tryLock(LockKey.WORK_ID, () -> {
                if (lostKey != null && nodeIdentity.equals(cacheService.getString(lostKey))) {
                    //竞争窗口内被释放回本节点（例如续期任务先于故障恢复执行），原ID仍可用
                    return currentWorkerId;
                }
                currentWorkerId = null;
                return claimWorkerId();
            });
            if (claimed == null) {
                log.error("==> [告警] 机器ID重新抢占失败，当前节点已停止生成ID，请检查机器位段配置与缓存可用性");
            } else {
                log.warn("==> 机器ID重新抢占成功，新机器ID={}，已恢复ID生成", claimed);
            }
        } catch (Throwable e) {
            log.error("==> [告警] 机器ID重新抢占异常，当前节点已停止生成ID", e);
        }
    }

    /**
     * 释放本机占用的 workerId（仅集群模式）
     */
    public void release() {
        if (!ClusterUtils.isClusterMode()) {
            return;
        }
        var workerId = currentWorkerId;
        if (workerId != null) {
            cacheService.remove(CacheKey.WORK_ID + workerId);
            currentWorkerId = null;
        }
    }

    /**
     * 读取机器位段配置并校验范围
     *
     * @param key          配置键
     * @param defaultValue 未配置时的默认值
     * @param label        配置含义（异常信息使用）
     * @return 机器位边界值
     */
    private static int cfgWorkerBound(String key, int defaultValue, String label) {
        int value = Solon.cfg().getInt(key, defaultValue);
        if (value < 0 || value > WORKER_MAX) {
            throw new RuntimeException("机器ID" + label + "[" + key + "]必须在0~" + WORKER_MAX + "之间，当前为" + value);
        }
        return value;
    }
}
