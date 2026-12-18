package com.openloom.core.domain.bizQuery;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 聚合查询结果（R6）：脚本方式返回脚本输出的标量指标，模型方式返回库内计数。
 * <p>只读结果，不得作为表单默认值或提交数据使用。</p>
 */
@Data
public class BizAggregateResult {
    /**
     * 聚合指标（键为指标名；模型方式固定为 count）
     */
    private Map<String, Object> values;
    /**
     * 总数语义：EXACT/ESTIMATED/UNKNOWN（聚合场景恒为精确）
     */
    private String totalMode;
    /**
     * 取数告警（能力不符、列裁剪等），无告警时为空列表
     */
    private List<String> warnings;
    /**
     * 执行耗时（毫秒）
     */
    private Long costMs;
    /**
     * 脚本生效版本号（模型方式为 null）
     */
    private Integer scriptVersion;
    /**
     * 取数方式：MODEL/SCRIPT
     */
    private String mode;
}
