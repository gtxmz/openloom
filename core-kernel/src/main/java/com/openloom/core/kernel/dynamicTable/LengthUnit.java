package com.openloom.core.kernel.dynamicTable;

/**
 * 文本列声明长度的计量单位
 * <p>varchar(n)/nvarchar(n)/nvarchar2(n) 的 n 在不同数据库里语义不同：字符语义按字符数，
 * 字节语义按字节数。配置期长度校验与上限提示必须按本枚举区分，否则会出现中文长度误报或超长漏报。
 */
public enum LengthUnit {
    /**
     * 字符（按字符数计量）
     */
    CHAR,
    /**
     * 字节（按字节数计量）
     */
    BYTE
}
