package com.openloom.core.domain.bizData;

import lombok.Data;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;
import java.util.Map;

/**
 * 业务数据聚合查询（只读统计入口，R6）。
 * <p>只用于读取聚合指标，不得作为表单默认值或提交数据的来源。</p>
 */
@Data
public class BizDataAggregateQuery {
    /**
     * 数据模型ID（必填）
     */
    @NotNull(message = "模型ID不能为空")
    private Long modelId;
    /**
     * 聚合查询方案ID（为空或方案为模型方式时按库内计数）
     */
    private Long planId;
    /**
     * 筛选条件（模型方式由库内计数校验字段，脚本方式要求脚本已声明过滤能力）
     */
    private List<BizDataFilter> filters;
    /**
     * 查询参数值（键为方案参数名；为空时按方案参数默认值）
     */
    private Map<String, Object> params;
}
