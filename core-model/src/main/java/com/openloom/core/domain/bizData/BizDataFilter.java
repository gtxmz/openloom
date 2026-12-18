package com.openloom.core.domain.bizData;

import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;

/**
 * 业务数据筛选条件（field 必须为模型已存在的数据库字段名，后端做白名单校验）
 */
@Data
public class BizDataFilter {
    @NotBlank(message = "筛选字段不能为空")
    private String field;
    private BizDataFilterOp op = BizDataFilterOp.eq;
    private Object value;
    /**
     * between 算子的第二个值
     */
    private Object value2;
}
