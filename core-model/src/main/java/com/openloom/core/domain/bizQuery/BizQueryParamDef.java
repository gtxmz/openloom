package com.openloom.core.domain.bizQuery;

import lombok.Data;
import org.noear.solon.validation.annotation.NotBlank;

/**
 * 查询方案参数定义：声明脚本可接收的入参及前端输入形态。
 */
@Data
public class BizQueryParamDef {
    /**
     * 参数名（脚本中按此键读取）
     */
    @NotBlank(message = "参数名不能为空")
    private String name;
    /**
     * 展示标签
     */
    private String label;
    /**
     * 值类型：STRING/NUMBER/DATE/DATETIME/BOOLEAN/DICT
     */
    private String type;
    /**
     * 是否必填
     */
    private Boolean required;
    /**
     * 默认值（字符串形式）
     */
    private String defaultValue;
    /**
     * 字典编码（type=DICT 时使用）
     */
    private String dictCode;
}
