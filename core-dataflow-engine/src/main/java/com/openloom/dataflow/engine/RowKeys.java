package com.openloom.dataflow.engine;

import java.util.Arrays;

/**
 * 行键：按列下标从行中提取值数组并预计算哈希，供聚合/行转列/关联/去重共用。
 * <p>相等语义与 {@code List<Object>} 键一致：逐元素 {@link Object#equals}（null 合法，
 * {@code Integer 1} 与 {@code Long 1L} 不相等）；预计算哈希避免逐次重算。</p>
 *
 * @since 0.0.1
 */
public final class RowKeys {

    private RowKeys() {
    }

    /**
     * 按列下标提取行键（空值原样保留为键分量）
     *
     * @param row     行
     * @param indexes 列下标
     * @return 行键
     */
    public static Key of(Row row, int[] indexes) {
        Object[] values = new Object[indexes.length];
        for (int i = 0; i < indexes.length; i++) {
            values[i] = row.get(indexes[i]);
        }
        return new Key(values);
    }

    /**
     * 按列下标提取行键，任一值为空时返回 null（SQL 等值关联不含空语义）
     *
     * @param row     行
     * @param indexes 列下标
     * @return 行键，含空值时为 null
     */
    public static Key ofNonNull(Row row, int[] indexes) {
        Object[] values = new Object[indexes.length];
        for (int i = 0; i < indexes.length; i++) {
            Object value = row.get(indexes[i]);
            if (value == null) {
                return null;
            }
            values[i] = value;
        }
        return new Key(values);
    }

    /**
     * 由已提取的值数组构造行键（调用方保证数组不再修改）
     *
     * @param values 键值
     * @return 行键
     */
    public static Key of(Object[] values) {
        return new Key(values);
    }

    /**
     * 行键：不可变值数组 + 预计算哈希
     */
    public static final class Key {
        /**
         * 键分量
         */
        private final Object[] values;
        /**
         * 预计算哈希
         */
        private final int hash;

        /**
         * 构造行键
         *
         * @param values 键分量
         */
        private Key(Object[] values) {
            this.values = values;
            this.hash = Arrays.hashCode(values);
        }

        /**
         * 键分量
         *
         * @param index 分量下标
         * @return 分量值
         */
        public Object value(int index) {
            return values[index];
        }

        /**
         * 键分量个数
         *
         * @return 个数
         */
        public int size() {
            return values.length;
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && hash == key.hash && Arrays.equals(values, key.values);
        }
    }
}
