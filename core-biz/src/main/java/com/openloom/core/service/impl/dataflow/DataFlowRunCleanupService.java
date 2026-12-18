package com.openloom.core.service.impl.dataflow;

import com.openloom.common.constant.ConfigKey;
import com.openloom.core.config.EasyQueryConfigType;
import com.openloom.dataflow.spi.DfRunStatusEnum;
import com.openloom.core.domain.dataflow.SysDataFlowRunEntity;
import com.openloom.core.domain.dataflow.SysDataFlowRunLogEntity;
import com.openloom.core.domain.dataflow.SysDataFlowRunNodeEntity;
import com.openloom.core.domain.dataflow.proxy.SysDataFlowRunEntityProxy;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.dataflow.IDataFlowRunCleanupService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * 数据流运行记录过期清理器：每日按保留天数物理删除运行实例及其节点记录、运行日志。
 * <p>删除顺序为 日志 → 节点记录 → 运行实例，主记录最后删除；任一步中断都不会出现「主记录还在、明细已缺」的
 * 残缺视图，且下次执行可继续回收。样例与输出正文文件在写入时按同一保留期另加缓冲设置到期时间，
 * 由平台过期文件任务回收，文件到期恒晚于记录清理，因此清理记录不会让仍在展示的正文提前失效。
 * 运行中的实例不清理。</p>
 */
@Component
@XSlf4j
public class DataFlowRunCleanupService extends BaseService<SysDataFlowRunEntity, SysDataFlowRunEntityProxy>
        implements IDataFlowRunCleanupService {

    /**
     * 每批处理的运行实例数：避免积压时一次性加载全量结果导致内存占用与长事务
     */
    private static final int BATCH = 200;

    /**
     * 配置缺失时的兜底保留天数
     */
    private static final int DEFAULT_EXP_DAYS = 7;

    @Inject
    private IConfigService configService;

    /**
     * 清理入口：保留天数取配置 {@link ConfigKey#DATAFLOW_RUN_EXP}，默认 7 天，为 0 表示永久保留。
     */
    @Override
    public void clearExpiredRuns() {
        var days = configService.getInteger(ConfigKey.DATAFLOW_RUN_EXP);
        if (days == null) {
            days = DEFAULT_EXP_DAYS;
        }
        var deadline = deadlineOf(days, LocalDateTime.now());
        if (deadline == null) {
            log.info("数据流运行记录保留天数为0，跳过清理");
            return;
        }
        var start = System.currentTimeMillis();
        var stat = new CleanStat();
        clearExpired(deadline, stat);
        log.info("数据流运行记录清理完成：截止[{}]，删除运行实例[{}]条、节点记录[{}]条、日志[{}]条，耗时[{}]ms",
                deadline, stat.runs, stat.nodes, stat.logs, System.currentTimeMillis() - start);
    }

    /**
     * 保留天数转截止时间：null 或非正数返回 null（表示不清理）
     *
     * @param days 保留天数
     * @param now  当前时间
     * @return 截止时间；不清理时为 null
     */
    static LocalDateTime deadlineOf(Integer days, LocalDateTime now) {
        return days == null || days <= 0 ? null : now.minusDays(days);
    }

    /**
     * 按运行实例主键游标分批清理：每批先删日志与节点记录，最后删运行实例
     *
     * @param deadline 截止时间（实例创建时间在该时间之前视为过期）
     * @param stat     本轮清理计数
     */
    private void clearExpired(LocalDateTime deadline, CleanStat stat) {
        long lastId = 0;
        while (true) {
            long cursor = lastId;//lambda捕获需effectively final
            try {
                var ids = db.queryable(SysDataFlowRunEntity.class)
                        .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                        .where(run -> {
                            run.createTime().le(deadline);
                            run.status().ne(DfRunStatusEnum.RUNNING);
                            run.id().gt(cursor);
                        })
                        .orderBy(run -> run.id().asc())
                        .limit(0, BATCH)
                        .select(run -> run.id())
                        .toList();
                if (ids.isEmpty()) {
                    return;
                }
                lastId = ids.getLast();
                //主记录最后删：中途中断时主记录仍在，下次执行重新回收本批明细
                stat.logs += (int) db.deletable(SysDataFlowRunLogEntity.class)
                        .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                        .where(runLog -> runLog.runId().in(ids))
                        .allowDeleteStatement(true).executeRows();
                stat.nodes += (int) db.deletable(SysDataFlowRunNodeEntity.class)
                        .where(runNode -> runNode.runId().in(ids))
                        .allowDeleteStatement(true).executeRows();
                //选中后状态若变化（正常不出现），该实例不删
                stat.runs += (int) db.deletable(SysDataFlowRunEntity.class)
                        .configure(config -> config.setConfigureArgument(Map.of(EasyQueryConfigType.IGNORE_COMP, true)))
                        .where(run -> {
                            run.id().in(ids);
                            run.status().ne(DfRunStatusEnum.RUNNING);
                        })
                        .allowDeleteStatement(true).executeRows();
                if (ids.size() < BATCH) {
                    return;
                }
            } catch (Throwable e) {
                //游标未推进，重试同一批会重复失败；记录后结束本轮，下轮继续
                log.error("数据流运行记录清理失败（运行实例游标={}），本轮结束", cursor, e);
                return;
            }
        }
    }

    /**
     * 本轮清理计数
     */
    private static final class CleanStat {
        /**
         * 删除的运行实例数
         */
        private int runs;
        /**
         * 删除的节点记录数
         */
        private int nodes;
        /**
         * 删除的运行日志数
         */
        private int logs;
    }
}
