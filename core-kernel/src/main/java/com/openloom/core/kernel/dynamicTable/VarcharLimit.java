package com.openloom.core.kernel.dynamicTable;

/**
 * 本方言 varchar 的声明长度上限（DDL 超长降级与配置期长度校验共用的单一事实源）
 *
 * @param maxLength 最大声明长度；为 null 表示该方言类型本身无长度限制
 * @param unit      计量单位；maxLength 为 null 时为 null
 * @param note      上限来源说明（随版本/页大小/字符集变化的口径提示）
 */
public record VarcharLimit(Integer maxLength, LengthUnit unit, String note) {

    /**
     * 声明长度是否超出本方言上限
     *
     * @param length 声明长度
     * @return true=超出；无长度限制的方言恒为 false
     */
    public boolean exceeds(int length) {
        return maxLength != null && length > maxLength;
    }
}
