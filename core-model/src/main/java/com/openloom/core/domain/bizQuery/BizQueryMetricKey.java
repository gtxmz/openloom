package com.openloom.core.domain.bizQuery;

import java.time.LocalDateTime;

/**
 * 查询监控计数的聚合键：租户 + 节点 + 模型 + 场景 + 脚本 + 版本 + 5 分钟桶起点。
 * <p>与 sys_biz_query_metric 唯一键一一对应，进程内累加与落库分组共用同一口径。</p>
 *
 * @param compId        租户ID
 * @param nodeId        节点ID（workerId）：每节点只写自己的行，避免直方图与最大耗时读改写互相覆盖
 * @param modelId       数据模型ID
 * @param scene         读场景
 * @param scriptId      脚本ID
 * @param scriptVersion 脚本版本号
 * @param bucketStart   桶起点（5 分钟对齐）
 */
public record BizQueryMetricKey(Long compId, Integer nodeId, Long modelId, String scene, Long scriptId,
                                Integer scriptVersion, LocalDateTime bucketStart) {
    /**
     * 桶粒度（分钟）
     */
    public static final int BUCKET_MINUTES = 5;

    /**
     * 计算所在桶起点（向下取整到 5 分钟）
     *
     * @param time 采样时间，null 视为当前时间
     * @return 桶起点（秒与纳秒清零）
     */
    public static LocalDateTime bucketOf(LocalDateTime time) {
        var base = (time == null ? LocalDateTime.now() : time).withSecond(0).withNano(0);
        return base.withMinute(base.getMinute() - base.getMinute() % BUCKET_MINUTES);
    }
}
