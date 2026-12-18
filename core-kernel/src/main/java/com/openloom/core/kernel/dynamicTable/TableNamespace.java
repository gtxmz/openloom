package com.openloom.core.kernel.dynamicTable;

import org.jspecify.annotations.Nullable;

/**
 * 数据库命名空间（目录 + 模式组合），供选表控件选择查看范围。
 * <p>不同数据库的层级含义不同：MySQL 只有目录（库名）、PostgreSQL 是目录（库）+ 模式、
 * SQL Server 是目录（库）+ 模式、Oracle/达梦只有模式（用户）。</p>
 *
 * @param catalog 目录名（可空）
 * @param schema  模式名（可空）
 * @param label   显示文本（catalog.schema 或单级名称）
 * @since 0.0.1
 */
public record TableNamespace(@Nullable String catalog, @Nullable String schema, String label) {
}
