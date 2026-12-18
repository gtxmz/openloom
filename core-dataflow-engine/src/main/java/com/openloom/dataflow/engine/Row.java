package com.openloom.dataflow.engine;

import java.util.Arrays;

/**
 * 数据流行：定长值数组，位置与所属 {@link ColumnSchema} 数组一一对应（不可变引用，值允许为空）。
 *
 * @since 0.0.1
 */
public final class Row {
    /**
     * 行值
     */
    private final Object[] values;

    /**
     * 以值数组构造行
     *
     * @param values 值数组（调用方不得再修改）
     */
    public Row(Object[] values) {
        this.values = values;
    }

    /**
     * 按列下标取值
     *
     * @param index 列下标
     * @return 列值，可为空
     */
    public Object get(int index) {
        return values[index];
    }

    /**
     * 列数
     *
     * @return 值个数
     */
    public int size() {
        return values.length;
    }

    /**
     * 值数组视图（只读语义，调用方不得修改）
     *
     * @return 内部值数组
     */
    public Object[] values() {
        return values;
    }

    @Override
    public String toString() {
        return "Row" + Arrays.toString(values);
    }
}
