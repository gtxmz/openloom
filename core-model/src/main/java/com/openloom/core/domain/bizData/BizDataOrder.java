package com.openloom.core.domain.bizData;

import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;

/**
 * 业务数据排序（field 必须为模型已存在的数据库字段名，dir 只能 asc/desc）
 */
@Data
public class BizDataOrder {
    @NotBlank(message = "排序字段不能为空")
    private String field;
    private String dir = "asc";
}
