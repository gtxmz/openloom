package com.openloom.core.domain.bizQuery;

import lombok.Data;

/**
 * 查询监控统计行：按（模型/场景/脚本/版本）聚合的调用量、失败与耗时指标。
 * <p>口径：calls 为窗口内运行日志行数（脚本/钩子方式每次调用都落行，模型方式仅落失败/慢查询/内存分页触顶）；
 * errorRate=failures/calls，timeoutRate=timeouts/calls，均保留 4 位小数（0~1 的比值）。</p>
 */
@Data
public class BizQueryMonitorItemDTO {
    /**
     * 数据模型ID
     */
    private Long modelId;
    /**
     * 读场景：LIST/BY_IDS/LOOKUP/AGGREGATE
     */
    private String scene;
    /**
     * 脚本ID（模型方式或钩子方式为 null）
     */
    private Long scriptId;
    /**
     * 脚本生效版本号（未知时为 null）
     */
    private Integer scriptVersion;
    /**
     * 调用次数
     */
    private long calls;
    /**
     * 失败次数（success=false）
     */
    private long failures;
    /**
     * 超时次数（错误摘要含 超时/timeout/timed out）
     */
    private long timeouts;
    /**
     * 慢查询次数（耗时不低于慢查询阈值）
     */
    private long slowCalls;
    /**
     * 内存分页触顶次数（错误摘要含 610/超过上限/缩小范围）
     */
    private long overflowCalls;
    /**
     * 平均耗时（毫秒）
     */
    private Long avgMs;
    /**
     * 耗时 P95（毫秒，窗口内耗时列表在内存计算）
     */
    private Long p95Ms;
    /**
     * 最大耗时（毫秒）
     */
    private Long maxMs;
    /**
     * 失败率（0~1，保留 4 位小数）
     */
    private Double errorRate;
    /**
     * 超时率（0~1，保留 4 位小数）
     */
    private Double timeoutRate;
}
