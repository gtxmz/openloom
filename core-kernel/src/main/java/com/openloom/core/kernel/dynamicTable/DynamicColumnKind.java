package com.openloom.core.kernel.dynamicTable;

/**
 * 动态表语义列类型（与具体数据库无关，由 {@link DynamicDatabase} 按方言翻译为物理类型）
 */
public enum DynamicColumnKind {
    /**
     * 长整型（雪花ID/外键引用）
     */
    ID,
    /**
     * 整型
     */
    INT,
    /**
     * 小数（length=精度p，scale=小数位s）
     */
    DECIMAL,
    /**
     * 定长字符串（length=长度）
     */
    STRING,
    /**
     * 大文本
     */
    LONG_TEXT,
    /**
     * 日期
     */
    DATE,
    /**
     * 时间（无原生类型的库映射为字符串）
     */
    TIME,
    /**
     * 日期时间
     */
    DATETIME,
    /**
     * 布尔
     */
    BOOLEAN,
    /**
     * 占位类型：注解未指定语义类型、由 dbType 写死物理类型时使用，不参与物理类型翻译
     */
    AUTO
}
