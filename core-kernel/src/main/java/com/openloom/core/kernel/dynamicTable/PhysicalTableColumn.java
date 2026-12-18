package com.openloom.core.kernel.dynamicTable;

import org.jspecify.annotations.Nullable;

/**
 * 物理表列的完整元数据（从已有数据库表导入数据模型时读取）
 *
 * @param name     列名（数据库原始大小写）
 * @param typeName 类型名（优先方言系统目录的真实类型定义，未实现该查询的方言为 JDBC 驱动翻译值，可能带精度段）
 * @param size     长度或精度（COLUMN_SIZE），读不到为 null
 * @param scale    标度（DECIMAL_DIGITS），读不到为 null
 * @param nullable 是否可空
 * @param remarks  列注释，可为 null
 * @param ordinal  列序（从1开始，导入时作为字段排序号）
 * @param primaryKey 是否主键列
 */
public record PhysicalTableColumn(String name, String typeName, @Nullable Integer size, @Nullable Integer scale,
                                  boolean nullable, @Nullable String remarks, int ordinal, boolean primaryKey) {

    /**
     * 非主键列（兼容既有调用）
     *
     * @param name     列名
     * @param typeName 类型名
     * @param size     长度或精度
     * @param scale    标度
     * @param nullable 是否可空
     * @param remarks  列注释
     * @param ordinal  列序
     */
    public PhysicalTableColumn(String name, String typeName, @Nullable Integer size, @Nullable Integer scale,
                               boolean nullable, @Nullable String remarks, int ordinal) {
        this(name, typeName, size, scale, nullable, remarks, ordinal, false);
    }
}
