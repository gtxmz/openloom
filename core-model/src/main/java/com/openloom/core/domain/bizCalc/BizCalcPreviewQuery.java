package com.openloom.core.domain.bizCalc;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 字段计算试算请求：按表单当前值计算（不落库、不改业务数据）。
 */
@Data
public class BizCalcPreviewQuery {
    /**
     * 数据模型ID
     */
    private Long modelId;
    /**
     * 业务数据行ID（编辑态传；新增态为空，仅影响幂等与留痕归属）
     */
    private Long recordId;
    /**
     * 表单当前值（key=字段键）；用于公式/关联/外部/脚本的入参
     */
    private Map<String, Object> data;
    /**
     * 目标字段（空=全部启用计算且开启试算的字段）
     */
    private List<String> fields = new ArrayList<>();
}
