package com.openloom.core.service.impl.cleanup;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.ConfigKey;
import com.openloom.core.constant.JobFireStatus;
import com.openloom.core.constant.JobName;
import com.openloom.core.domain.cluster.SysJobFireEntity;
import com.openloom.core.domain.task.SysTaskEntity;
import com.openloom.core.service.ILogCleanupTask;
import com.openloom.core.service.bizData.IBizDataDraftService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.file.IFileService;
import com.openloom.core.service.bizQuery.IBizQueryRunLogService;
import com.openloom.core.service.dataflow.IDataFlowRunCleanupService;
import com.openloom.core.service.impl.notice.NoticeReadCleanupService;
import com.openloom.core.service.log.ILogService;
import com.openloom.core.utils.DbUtils;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Init;
import org.noear.solon.annotation.Inject;
import org.noear.solon.scheduling.ScheduledAnno;
import org.noear.solon.scheduling.annotation.Scheduled;
import org.noear.solon.scheduling.scheduled.manager.IJobManager;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 每日集中清理服务：系统内所有「一天一次」的数据清理统一由本服务注册的单个定时任务串行执行，
 * 替代各业务服务各自注册的清理任务。每步异常隔离，单步失败不影响后续步骤。
 * <p>清除同步锁缓存属于进程内内存治理、按节点各自执行，仍保留在 CorePlugin，不并入本入口。</p>
 */
@Component
@XSlf4j
public class DailyCleanupService {
    /**
     * 统一清理任务名
     */
    private static final String JOB_NAME = JobName.DAILY_CLEANUP;
    /**
     * 每日 00:07 执行（避开零点业务高峰）
     */
    private static final String CRON = "0 7 0 * * ?";
    /**
     * 历史种子任务名：旧版「清除过期日志|文件」
     */
    private static final String LEGACY_TASK_NAME = "清除过期日志|文件";
    /**
     * 旧种子脚本的识别特征：全部命中才判定为系统内置脚本，改过脚本的自定义任务不自动停用
     */
    private static final List<String> LEGACY_SCRIPT_MARKS = List.of("clearExpLog(", "deleteOrphanedFiles(");
    /**
     * 定时任务触发记录每批删除条数
     */
    private static final int FIRE_CLEAN_BATCH = 1000;

    @Inject
    private ILogService logService;
    @Inject
    private IFileService fileService;
    @Inject
    private IConfigService configService;
    @Inject
    private IBizDataDraftService bizDataDraftService;
    @Inject
    private NoticeReadCleanupService noticeReadCleanupService;
    @Inject
    private IDataFlowRunCleanupService dataFlowRunCleanupService;
    @Inject
    private IBizQueryRunLogService bizQueryRunLogService;
    @Inject
    private BizCalcTraceCleanupService bizCalcTraceCleanupService;
    @Inject
    private IJobManager jobManager;
    @Inject
    private ICacheService cacheService;
    /**
     * 可选模块注册的扩展清理任务（启动期收集）
     */
    private volatile List<ILogCleanupTask> extensionTasks = List.of();

    /**
     * 启动时注册每日集中清理任务（所有节点统一注册，是否执行由协调层按 LEADER_ONLY 认领决定），并停用旧种子清理任务
     */
    @Init
    public void init() {
        extensionTasks = new ArrayList<>(Solon.context().getBeansOfType(ILogCleanupTask.class));
        stopLegacyTask();
        if (jobManager.jobExists(JOB_NAME)) {
            log.warn("定时任务名[{}]已被占用，每日集中清理未注册，请检查任务管理中的同名任务", JOB_NAME);
            return;
        }
        Scheduled scheduled = new ScheduledAnno()
                .name(JOB_NAME)
                .cron(CRON)
                .enable(true)
                .zone("Asia/Shanghai");
        jobManager.jobAdd(JOB_NAME, scheduled, _ -> runDailyCleanup());
        log.info("每日集中清理任务已注册：cron[{}]", CRON);
    }

    /**
     * 执行每日集中清理：各步骤串行，单步失败记录后继续执行后续步骤
     */
    public void runDailyCleanup() {
        //启动期与任务注册存在时序竞态，执行前再兜底停用一次旧任务
        stopLegacyTask();
        var start = System.currentTimeMillis();
        log.info("[每日清理] 开始执行");
        step("清理过期日志与文件", this::clearExpiredLogsAndFiles);
        step("清理过期业务数据草稿", bizDataDraftService::cleanExpiredDrafts);
        step("清理过期流程消息已读记录", noticeReadCleanupService::clearExpiredReadFlowMessages);
        step("清理过期数据流运行记录", dataFlowRunCleanupService::clearExpiredRuns);
        step("清理过期业务查询监控计数", bizQueryRunLogService::cleanExpiredMetrics);
        step("清理过期字段计算留痕", bizCalcTraceCleanupService::clearExpiredTrace);
        step("清理过期定时任务触发记录", this::cleanupJobFire);
        for (var task : extensionTasks) {
            step(task.name(), task::cleanup);
        }
        log.info("[每日清理] 执行结束，总耗时 {}ms", System.currentTimeMillis() - start);
    }

    /**
     * 清理过期定时任务触发协调记录：仅删除终态行，按 fireTime 判定保留期（MISSED 行 insert 时已写 finishTime，统一用 fireTime 覆盖全部终态）
     */
    private void cleanupJobFire() {
        var days = configService.getInteger(ConfigKey.JOB_FIRE_RETAIN_DAYS);
        if (days == null || days <= 0) {
            return;
        }
        cleanupJobFire(DbUtils.getEasyEntityQuery(), days);
    }

    /**
     * 按保留天数清理过期定时任务触发记录（仅终态行按 fireTime 判定），分页批删
     *
     * @param db   数据源
     * @param days 保留天数（大于0）
     * @return 删除条数
     */
    static long cleanupJobFire(EasyEntityQuery db, int days) {
        var cutoff = LocalDate.now().minusDays(days).atStartOfDay();
        var terminalStatuses = List.of(
                JobFireStatus.SUCCESS.name(), JobFireStatus.FAILED.name(),
                JobFireStatus.SKIPPED.name(), JobFireStatus.MISSED.name());
        long total = 0;
        while (true) {
            var ids = db.queryable(SysJobFireEntity.class)
                    .where(f -> f.status().in(terminalStatuses))
                    .where(f -> f.fireTime().lt(cutoff))
                    .orderBy(f -> f.id().asc())
                    .limit(0, FIRE_CLEAN_BATCH)
                    .select(f -> f.id())
                    .toList();
            if (ids.isEmpty()) {
                break;
            }
            total += db.deletable(SysJobFireEntity.class)
                    .where(f -> f.id().in(ids))
                    .executeRows();
            if (ids.size() < FIRE_CLEAN_BATCH) {
                break;
            }
        }
        if (total > 0) {
            log.info("[每日清理] 清理过期定时任务触发记录[{}]条，保留[{}]天", total, days);
        }
        return total;
    }

    /**
     * 过期日志与孤儿文件：日志各表按各自保留期清理，孤儿文件按文件保留天数清理
     */
    private void clearExpiredLogsAndFiles() {
        logService.clearExpLog();
        var days = configService.getInteger(ConfigKey.FILE_EXP);
        if (days != null && days > 0) {
            fileService.deleteOrphanedFiles(days);
        }
    }

    /**
     * 单步执行：记录耗时，异常仅记录不中断后续步骤
     *
     * @param label  步骤名称
     * @param action 清理动作
     */
    private void step(String label, Runnable action) {
        var start = System.currentTimeMillis();
        try {
            action.run();
            log.info("[每日清理][{}] 完成，耗时 {}ms", label, System.currentTimeMillis() - start);
        } catch (Throwable e) {
            log.error("[每日清理][{}] 失败（后续步骤继续），耗时 {}ms", label, System.currentTimeMillis() - start, e);
        }
    }

    /**
     * 停用旧种子清理任务「清除过期日志|文件」：仅当其脚本仍为系统内置版时停用（改过脚本的自定义任务只告警）；
     * 同时从调度中移除，兜住启动期与任务服务异步注册的时序竞态。幂等。
     */
    private void stopLegacyTask() {
        var db = DbUtils.getEasyEntityQuery();
        var legacy = db.queryable(SysTaskEntity.class)
                .where(task -> task.name().eq(LEGACY_TASK_NAME))
                .firstOrNull();
        boolean autoStopped = false;
        if (legacy != null && Boolean.TRUE.equals(legacy.getEnable())) {
            if (!isLegacyBuiltinScript(legacy.getScript())) {
                log.warn("旧清理任务[{}]的脚本已被自定义，未自动停用；如无需保留请手动停用（每日清理已由[{}]统一接管）",
                        LEGACY_TASK_NAME, JOB_NAME);
            } else {
                db.updatable(SysTaskEntity.class)
                        .where(task -> task.name().eq(LEGACY_TASK_NAME))
                        .setColumns(task -> task.enable().set(false))
                        .executeRows();
                cacheService.removeKeys(List.of(CacheKey.TASK + ":" + LEGACY_TASK_NAME));
                autoStopped = true;
                log.info("旧清理任务[{}]已自动停用，其清理内容由[{}]统一执行", LEGACY_TASK_NAME, JOB_NAME);
            }
        }
        if (jobManager.jobExists(LEGACY_TASK_NAME)) {
            jobManager.jobRemove(LEGACY_TASK_NAME);
            if (!autoStopped) {
                log.info("旧清理任务[{}]已从调度中移除", LEGACY_TASK_NAME);
            }
        }
    }

    /**
     * 判断旧任务脚本是否仍为系统内置版（含全部识别特征）
     *
     * @param script 任务脚本
     * @return 是否内置版脚本
     */
    private boolean isLegacyBuiltinScript(String script) {
        if (script == null) {
            return false;
        }
        for (var mark : LEGACY_SCRIPT_MARKS) {
            if (!script.contains(mark)) {
                return false;
            }
        }
        return true;
    }
}
