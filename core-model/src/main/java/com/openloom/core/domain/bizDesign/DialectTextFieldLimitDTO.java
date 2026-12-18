package com.openloom.core.domain.bizDesign;

import lombok.Data;

/**
 * 当前默认数据源的文本字段长度上限（供设计器动态限制长度输入与提示）
 * <p>纯静态事实，取自方言能力表，不查库；前端没有方言概念，上限一律由后端下发，
 * 保存时后端仍会按同一口径重新校验。
 */
@Data
public class DialectTextFieldLimitDTO {
    /**
     * 方言枚举名（如 MYSQL/ORACLE）；默认数据源的数据库类型无法识别时为 null
     */
    private String dialect;
    /**
     * 方言展示名（如 MySQL/达梦）；无法识别时为「未识别」
     */
    private String dialectName;
    /**
     * 文本字段最大可声明长度；为 null 表示该方言无长度限制或无法识别
     */
    private Integer maxLength;
    /**
     * 计量单位：CHAR=字符数、BYTE=字节数；maxLength 为 null 时为 null
     */
    private String unit;
    /**
     * 上限来源说明（数值随版本/页大小/字符集变化的提示）
     */
    private String note;
}
