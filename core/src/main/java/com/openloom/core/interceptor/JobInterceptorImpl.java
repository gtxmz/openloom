package com.openloom.core.interceptor;

import cn.hutool.core.date.DateUtil;
import cn.hutool.core.date.TimeInterval;
import com.openloom.common.utils.BeanUtils;
import com.openloom.common.utils.IdUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.utils.ThreadUtils;
import com.openloom.core.constant.JobTriggerType;
import com.openloom.core.domain.log.SysTaskLogEntity;
import com.openloom.core.service.cluster.INodeRegistryService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.service.log.ILogService;
import com.openloom.core.service.task.IJobCoordinator;
import com.openloom.core.service.task.ITaskService;
import com.openloom.core.service.task.JobClaim;
import com.openloom.core.service.task.JobScheduleModes;
import com.openloom.core.service.task.JobTrigger;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.utils.ClusterUtils;
import com.openloom.core.utils.CronUtils;
import com.openloom.core.utils.IpUtils;
import com.openloom.core.utils.TaskUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.core.wrap.MethodWrap;
import org.noear.solon.scheduling.scheduled.Job;
import org.noear.solon.scheduling.scheduled.JobHandler;
import org.noear.solon.scheduling.scheduled.JobHandlerChain;
import org.noear.solon.scheduling.scheduled.JobInterceptor;
import org.noear.solon.scheduling.scheduled.proxy.JobHandlerMethodProxy;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 定时任务执行前拦截：先向协调层认领本次计划，认领成功才执行并记录日志。
 * <p>认领失败（已被他节点执行/已完成/超出漏执行窗口）静默返回，不写日志。</p>
 */
@XSlf4j
@Component
public class JobInterceptorImpl implements JobInterceptor {
    @Inject
    protected ITaskService taskService;
    @Inject
    protected IUserService userService;
    @Inject
    protected ILogService logService;
    @Inject
    protected IJobCoordinator jobCoordinator;
    @Inject
    protected INodeRegistryService nodeRegistry;

    @Override
    public void doIntercept(Job job, JobHandler handler) throws Throwable {
        String name = job.getName();
        if (StringUtils.isEmpty(name) && job.getScheduled() != null) {
            name = job.getScheduled().name();
        }
        var task = taskService.getTask(name);
        var nodeKey = nodeRegistry.getNodeId();
        var triggerType = resolveTriggerType();
        var mode = task != null && task.getId() != null
                ? JobScheduleModes.parse(task.getScheduleMode())
                : JobScheduleModes.builtin(name);
        var trigger = new JobTrigger(name,
                task == null ? null : task.getId(),
                resolveFireTime(job, triggerType),
                mode,
                triggerType,
                JobScheduleModes.scope(mode, nodeKey));
        var claimOpt = jobCoordinator.claim(trigger);
        if (claimOpt.isEmpty()) {
            return;
        }
        var claim = claimOpt.get();
        //内置任务在任务表中没有行；非内置任务查不到说明已被删除，禁用任务也不得继续执行
        if (task == null && !JobScheduleModes.isBuiltin(name)) {
            log.warn("定时任务[{}]已不存在，跳过本次执行", name);
            jobCoordinator.skip(claim, "任务不存在");
            return;
        }
        if (task != null && task.getId() != null && !Boolean.TRUE.equals(task.getEnable())) {
            log.warn("定时任务[{}]已禁用，跳过本次执行", name);
            jobCoordinator.skip(claim, "任务已禁用");
            return;
        }
        var timer = DateUtil.timer();
        var logEntity = buildLogEntity(name, task == null ? null : task.getId(), claim, handler);
        if (task == null) {
            log.error("未找到定时任务[{}]的信息", name);
        }
        var logInserted = false;
        var runLocked = false;
        var skipped = false;
        LeaseRenewGuard leaseRenewGuard = null;
        try {
            leaseRenewGuard = startLeaseRenewer(claim);
            if (task != null && task.getId() != null && !Boolean.TRUE.equals(task.getConcurrent())
                    && !jobCoordinator.tryLockRun(name, trigger.nodeScope())) {
                skipped = true;
                handlerSkip(name, task.getId(), logEntity, claim, timer);
                return;
            }
            runLocked = true;
            jobCoordinator.markRunning(claim);
            log.info("开始执行定时任务：{}", name);
            TaskUtils.setTaskName(StringUtils.isEmpty(name) ? "未命名的定时任务" : name);
            //数据流任务运行时记录关联本次任务日志
            TaskUtils.setTaskLogId(logEntity.getId());
            if (task != null) {
                if (task.getCompId() != null) {
                    AuthSupport.setCompId(task.getCompId());
                }
                logEntity.setCompId(AuthSupport.getCompId());
                if (task.getUserId() != null) {
                    var userEntity = userService.getById(task.getUserId());
                    if (userEntity != null) {
                        AuthSupport.setUserInfo(userEntity.toUserInfo(), false);
                        logEntity.setUserId(task.getUserId());
                    } else {
                        log.error("定时任务[{}]所绑定的用户ID[{}]不存在！", name, task.getUserId());
                    }
                }
                //更新上次执行时间及下次执行时间
                taskService.updateRunTime(task.getId(), true, true);
            } else {
                taskService.updateBuildInTaskLastRunTime(name);
            }
            //同步写入数据库：保证执行结束后的状态更新一定落在已存在的行上（插入失败不阻断任务执行）
            logInserted = insertTaskLog(logEntity);
            handler.handle(job.getContext());
            log.info("定时任务执行结束：{}", name);
        } catch (Throwable e) {
            logEntity.setStackTrace(StringUtils.getStackTrace(e));
            logEntity.setSuccess(false);
            log.error("定时任务执行失败", e);
            throw e;
        } finally {
            if (leaseRenewGuard != null) {
                leaseRenewGuard.stop();
            }
            TaskUtils.clear();
            AuthSupport.clear();
            if (logEntity.getSuccess() == null) {
                logEntity.setSuccess(true);
            }
            logEntity.setCost(timer.interval());
            if (logInserted) {
                //异步回填状态与耗时：插入已完成，不存在先后顺序问题；跨线程只传递不可变值
                updateTaskLogAsync(logEntity.getId(), logEntity.getStackTrace(),
                        Boolean.TRUE.equals(logEntity.getSuccess()), logEntity.getCost(), logEntity.getCompId());
            } else if (!skipped) {
                log.warn("定时任务[{}]日志未写入成功，本次跳过状态回填（如日志表未就绪或写入异常，请查看上方错误日志）", name);
            }
            if (!skipped) {
                jobCoordinator.finish(claim, Boolean.TRUE.equals(logEntity.getSuccess()),
                        logEntity.getStackTrace(), logInserted ? logEntity.getId() : null);
            }
            if (runLocked) {
                jobCoordinator.unlockRun(name, trigger.nodeScope());
            }
        }
    }

    /**
     * 执行期租约续租守护：长任务超过认领租约（默认600s）时定期刷新 lockExpireTime，
     * 避免被补偿扫描误判为失联而回收重跑
     */
    private LeaseRenewGuard startLeaseRenewer(JobClaim claim) {
        if (claim.fireId() == null) {
            return null;
        }
        var intervalMs = Math.max(1000L, jobCoordinator.claimLeaseSeconds() / 3 * 1000L);
        var done = new AtomicBoolean(false);
        var thread = Thread.ofVirtual().name("openloom-job-lease-" + claim.jobKey()).start(() -> {
            while (!done.get()) {
                try {
                    Thread.sleep(intervalMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                if (done.get()) {
                    return;
                }
                try {
                    if (!jobCoordinator.renew(claim)) {
                        log.warn("定时任务[{}]认领租约续租被拒绝（认领已失效），停止续租", claim.jobKey());
                        return;
                    }
                } catch (Throwable e) {
                    log.warn("定时任务[{}]认领租约续租失败：{}", claim.jobKey(), e.getMessage());
                }
            }
        });
        return new LeaseRenewGuard(thread, done);
    }

    private record LeaseRenewGuard(Thread thread, AtomicBoolean done) {
        void stop() {
            done.set(true);
            thread.interrupt();
        }
    }

    /**
     * 并发保护跳过：记录任务日志、协调行置 SKIPPED，并仅刷新下次执行时间
     */
    private void handlerSkip(String name, Long taskId, SysTaskLogEntity logEntity, JobClaim claim,
                             TimeInterval timer) {
        var reason = "当前任务配置禁止并发执行，由于之前任务仍在执行中，本次跳过执行";
        logEntity.setSuccess(false);
        logEntity.setStackTrace(reason);
        logEntity.setCost(timer.interval());
        insertTaskLog(logEntity);
        jobCoordinator.skip(claim, reason);
        taskService.updateRunTime(taskId, false, true);
        log.warn("定时任务[{}]跳过执行：{}", name, reason);
    }

    /**
     * 本次执行的日志行：协调字段取认领凭证，避免与本节点其他执行混淆
     */
    private SysTaskLogEntity buildLogEntity(String name, Long taskId, JobClaim claim, JobHandler handler) {
        var logEntity = new SysTaskLogEntity();
        logEntity.setId(IdUtils.getId());
        logEntity.setNodeId(IdUtils.getWorkerId());
        logEntity.setName(name);
        logEntity.setTime(ClusterUtils.now());
        logEntity.setTaskId(taskId);
        logEntity.setUserId(AuthSupport.getLoginId());
        logEntity.setJobFireId(claim.fireId());
        logEntity.setFireTime(claim.fireTime());
        logEntity.setScheduleMode(claim.scheduleMode().name());
        logEntity.setTriggerType(claim.triggerType().name());
        logEntity.setNodeKey(claim.nodeKey());
        var localMachineIp = String.join(",", IpUtils.getLocal());
        logEntity.setMachineIp(localMachineIp.length() > 255 ? localMachineIp.substring(0, 255) : localMachineIp);
        //补齐日志定位信息（原先在异步线程里改同一个实体，改为插入前在主线程完成，避免跨线程可见性风险）
        if (handler instanceof JobHandlerChain chain) {
            Object handlerInChain = BeanUtils.getFieldValue(chain, "handler");
            if (handlerInChain instanceof JobHandlerMethodProxy proxy) {
                Object methodWrap = BeanUtils.getFieldValue(proxy, "mw");
                if (methodWrap instanceof MethodWrap mw) {
                    logEntity.setMethod(mw.getOwnerClz().getName() + "::" + mw.getMethod().getName());
                }
            }
        }
        if (logEntity.getMethod() == null) {
            logEntity.setMethod(handler.getClass().getName());
        }
        return logEntity;
    }

    /**
     * 手动触发由 TaskService 打标；其余一律视为 cron 到点
     */
    private JobTriggerType resolveTriggerType() {
        var raw = TaskUtils.getTriggerType();
        if (raw == null) {
            return JobTriggerType.CRON;
        }
        try {
            return JobTriggerType.valueOf(raw);
        } catch (IllegalArgumentException e) {
            return JobTriggerType.CRON;
        }
    }

    /**
     * 计划时刻：补偿/重试派发沿用协调行上的原计划时刻；cron 到点反解；人工触发取当前时刻（毫秒精度，以区分同秒多次触发）
     */
    private LocalDateTime resolveFireTime(Job job, JobTriggerType triggerType) {
        var override = TaskUtils.getFireTimeOverride();
        if (override != null) {
            return override;
        }
        if (triggerType != JobTriggerType.CRON) {
            return ClusterUtils.now().truncatedTo(ChronoUnit.MILLIS);
        }
        var scheduled = job.getScheduled();
        var last = scheduled == null ? null
                : CronUtils.getLastExecutionTime(scheduled.cron(), scheduled.zone(), ClusterUtils.nowMillis());
        return last != null ? last : ClusterUtils.now().truncatedTo(ChronoUnit.MILLIS);
    }

    /**
     * 同步插入任务日志（带异常兜底：日志失败不影响任务本身执行）
     *
     * @param logEntity 任务日志实体（调用方持有，插入后不再被跨线程修改）
     * @return 插入成功返回true
     */
    private boolean insertTaskLog(SysTaskLogEntity logEntity) {
        try {
            logService.addTaskLog(logEntity);
            return true;
        } catch (Throwable e) {
            log.error("定时任务日志写入数据库失败，任务继续执行", e);
            return false;
        }
    }

    /**
     * 异步回填任务日志状态与耗时（只传递不可变值，不共享可变实体）
     *
     * @param id         日志ID
     * @param stackTrace 异常堆栈
     * @param success    是否成功
     * @param cost       执行耗时（毫秒）
     * @param compId     租户ID（异步线程内恢复租户上下文）
     */
    private void updateTaskLogAsync(Long id, String stackTrace, boolean success, long cost, Long compId) {
        ThreadUtils.run(() -> {
            try {
                if (compId != null) {
                    AuthSupport.setCompId(compId);
                }
                logService.updateTaskLog(id, stackTrace, success, cost);
            } catch (Throwable e) {
                log.error("定时任务日志状态回填失败（日志行可能存在，但状态与耗时为执行前快照）", e);
            } finally {
                AuthSupport.clear();
            }
        });
    }
}
