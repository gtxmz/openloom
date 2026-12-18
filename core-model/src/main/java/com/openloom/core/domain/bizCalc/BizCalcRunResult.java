package com.openloom.core.domain.bizCalc;

import lombok.Data;

import java.util.List;

/**
 * 字段计算结果集（试算与单条重算共用）：逐字段状态、试算令牌与总耗时。
 */
@Data
public class BizCalcRunResult {
    /**
     * 字段结果明细（按依赖顺序）
     */
    private List<BizCalcValue> items;
    /**
     * 试算令牌（仅试算返回；提交时随请求带上用于差异确认，10 分钟有效）
     */
    private String trialToken;
    /**
     * 总耗时（毫秒）
     */
    private Integer costMs;
}
