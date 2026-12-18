package com.openloom.core.service.impl.cleanup;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.openloom.common.constant.ConfigKey;
import com.openloom.core.domain.bizQuery.SysBizCalcTraceEntity;
import com.openloom.core.service.config.IConfigService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.time.LocalDateTime;

/**
 * 字段计算留痕清理：按保留期分批物理删除过期留痕，避免 sys_biz_calc_trace 无界增长。
 * <p>保留天数取 {@code open-loom.biz.calc.trace-exp}（默认 30 天，0 表示永久保留）；
 * 按 id 游标每批 500 行删除，避免大表一次性删除形成长事务与复制延迟。</p>
 */
@Component
@XSlf4j
public class BizCalcTraceCleanupService {
    /**
     * 留痕默认保留天数
     */
    private static final int DEFAULT_EXP_DAYS = 30;
    /**
     * 单批删除行数
     */
    private static final int BATCH_SIZE = 500;

    @Inject
    private EasyEntityQuery db;
    @Inject
    private IConfigService configService;

    /**
     * 清理过期计算留痕（每日集中清理调用）
     */
    public void clearExpiredTrace() {
        var days = configService.getInteger(ConfigKey.BIZ_CALC_TRACE_EXP);
        int keepDays = days == null ? DEFAULT_EXP_DAYS : days;
        if (keepDays <= 0) {
            log.info("[计算留痕] 保留天数配置为 {}，跳过清理", keepDays);
            return;
        }
        var deadline = LocalDateTime.now().minusDays(keepDays);
        int total = 0;
        long lastId = 0;
        while (true) {
            long cursor = lastId;
            var ids = db.queryable(SysBizCalcTraceEntity.class)
                    .where(t -> {
                        t.createTime().le(deadline);
                        t.id().gt(cursor);
                    })
                    .orderBy(t -> t.id().asc())
                    .limit(0, BATCH_SIZE)
                    .select(t -> t.id())
                    .toList();
            if (ids.isEmpty()) {
                break;
            }
            lastId = ids.getLast();
            total += (int) db.deletable(SysBizCalcTraceEntity.class)
                    .where(t -> t.id().in(ids))
                    .allowDeleteStatement(true)
                    .executeRows();
            if (ids.size() < BATCH_SIZE) {
                break;
            }
        }
        log.info("[计算留痕] 清理过期留痕 {} 条（保留 {} 天，截止 {}）", total, keepDays, deadline);
    }
}
