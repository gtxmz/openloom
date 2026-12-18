package com.openloom.dataflow.engine;

import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;

/**
 * 数据流列结构：列名 + 平台语义类型（跨数据源统一口径，供行转列/聚合等处理节点与 API 输出裁剪使用）。
 *
 * @param name 列名
 * @param kind 平台语义列类型，未知时为 {@link DynamicColumnKind#AUTO}
 * @param physicalType 原始物理类型名（可空，调试展示用）
 * @since 0.0.1
 */
public record ColumnSchema(String name, DynamicColumnKind kind, String physicalType) {

    /**
     * 紧凑构造器：语义类型缺失时归一为 AUTO，保证 kind() 永不为 null
     */
    public ColumnSchema {
        if (kind == null) {
            kind = DynamicColumnKind.AUTO;
        }
    }

    /**
     * 构造未知类型的列
     *
     * @param name 列名
     * @return 列结构
     */
    public static ColumnSchema of(String name) {
        return new ColumnSchema(name, DynamicColumnKind.AUTO, null);
    }
}
