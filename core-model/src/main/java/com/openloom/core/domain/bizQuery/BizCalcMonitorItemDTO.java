package com.openloom.core.domain.bizQuery;

import lombok.Data;

/**
 * 字段计算监控明细：统计窗口内按（模型/字段/阶段）聚合计算留痕，用于观察失败率与耗时。
 */
@Data
public class BizCalcMonitorItemDTO {
    /**
     * 数据模型ID
     */
    private Long modelId;
    /**
     * 字段标识
     */
    private String fieldKey;
    /**
     * 触发阶段：TRIAL/SUBMIT/TASK_SAVE/APPLY/IMPORT/RECALC
     */
    private String stage;
    /**
     * 计算次数
     */
    private Long calls;
    /**
     * 失败次数
     */
    private Long failures;
    /**
     * 平均耗时（毫秒）
     */
    private Long avgMs;
    /**
     * 最大耗时（毫秒）
     */
    private Long maxMs;
}
