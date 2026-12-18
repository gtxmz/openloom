package com.openloom.core.domain.bizCalc;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 单条重算请求：只重算指定字段并写库留痕（不重算未列出的计算字段）。
 */
@Data
public class BizCalcRecalcQuery {
    /**
     * 数据模型ID
     */
    private Long modelId;
    /**
     * 业务数据行ID
     */
    private Long recordId;
    /**
     * 目标计算字段键（空=该行全部允许重算的物化计算字段）
     */
    private List<String> fields = new ArrayList<>();
}
