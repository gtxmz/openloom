package com.openloom.core.kernel.dynamicTable;

import lombok.Getter;

/**
 * 动态表列定义（与具体数据库无关，由 {@link DynamicDatabase} 按方言翻译为物理类型）
 * 链式构造示例：DynamicColumn.of("name", DynamicColumnKind.STRING).length(50).notNull().comment("名称")
 */
@Getter
public class DynamicColumn {
    /**
     * 列名（字母开头，仅字母/数字/下划线）
     */
    private final String name;
    /**
     * 语义列类型
     */
    private final DynamicColumnKind kind;
    /**
     * STRING=长度；DECIMAL=精度p；其余类型忽略
     */
    private Integer length;
    /**
     * 仅 DECIMAL 使用：小数位s
     */
    private Integer scale;
    /**
     * 是否非空
     */
    private boolean notNull;
    /**
     * DEFAULT 字面量（原样拼接进建表/补列 DDL，如 "''"、"0"），可为空；建表与补列均拼接
     */
    private String defaultValue;
    /**
     * 列注释，可为空
     */
    private String comment;
    /**
     * 写死物理列类型（如注解 dbType），非空时优先于 kind 翻译
     */
    private String dbType;
    /**
     * 是否主键
     */
    private boolean primaryKey;
    /**
     * 声明长度是否为「最小容量」语义：加密列密文膨胀上界口径——物理列容量 ≥ 声明即视为对齐
     * （历史更大声明承载过的列不缩列）；false（默认）为精确长度严格比对
     */
    private boolean capacityAtLeast;

    private DynamicColumn(String name, DynamicColumnKind kind) {
        this.name = name;
        this.kind = kind;
    }

    /**
     * 创建列定义
     *
     * @param name 列名（字母开头，仅字母/数字/下划线）
     * @param kind 语义列类型
     * @return 列定义
     */
    public static DynamicColumn of(String name, DynamicColumnKind kind) {
        return new DynamicColumn(name, kind);
    }

    /**
     * 设置长度/精度
     *
     * @param length STRING=长度；DECIMAL=精度p；其余类型忽略
     * @return 当前对象（链式调用）
     */
    public DynamicColumn length(int length) {
        this.length = length;
        return this;
    }

    /**
     * 标记声明长度为最小容量（物理列容量 ≥ 声明即视为对齐）
     *
     * @return 当前对象（链式调用）
     */
    public DynamicColumn capacityAtLeast() {
        this.capacityAtLeast = true;
        return this;
    }

    /**
     * 设置小数位
     *
     * @param scale 仅 DECIMAL 使用：小数位s
     * @return 当前对象（链式调用）
     */
    public DynamicColumn scale(int scale) {
        this.scale = scale;
        return this;
    }

    /**
     * 标记为非空
     *
     * @return 当前对象（链式调用）
     */
    public DynamicColumn notNull() {
        this.notNull = true;
        return this;
    }

    /**
     * 设置 DEFAULT 字面量
     *
     * @param defaultValue DDL 字面量（如 "''"、"0"），原样拼接，调用方保证方言合法
     * @return 当前对象（链式调用）
     */
    public DynamicColumn defaultValue(String defaultValue) {
        this.defaultValue = defaultValue;
        return this;
    }

    /**
     * 设置列注释
     *
     * @param comment 注释文本
     * @return 当前对象（链式调用）
     */
    public DynamicColumn comment(String comment) {
        this.comment = comment;
        return this;
    }

    /**
     * 设置写死物理列类型
     *
     * @param dbType 物理类型字符串（如 "geometry"），非空时优先于 kind 翻译
     * @return 当前对象（链式调用）
     */
    public DynamicColumn dbType(String dbType) {
        this.dbType = dbType;
        return this;
    }

    /**
     * 标记为主键
     *
     * @return 当前对象（链式调用）
     */
    public DynamicColumn primaryKey() {
        this.primaryKey = true;
        return this;
    }
}
