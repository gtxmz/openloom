package com.openloom.dataflow.engine;

/**
 * 物化预算：作用于聚合/关联/排序/行转列等必须落内存的节点（超限抛明确异常，不静默截断），
 * 同时作为分支节点广播滑窗的滞后上限（超过时等待最慢分支，整体按最慢分支背压）。
 *
 * @param maxRows 最大行数
 * @param maxBytes 最大字节数（按行值粗略估算）
 * @since 0.0.1
 */
public record MaterializeBudget(long maxRows, long maxBytes) {

    /**
     * 默认预算：5 万行 / 32MB
     */
    public static final MaterializeBudget DEFAULT = new MaterializeBudget(50_000L, 32L * 1024 * 1024);

    /**
     * 按配置值装配预算：某项缺失或非正数时该项回退默认值
     *
     * @param maxRows  配置的行数上限，可空
     * @param maxBytes 配置的字节上限，可空
     * @return 预算
     */
    public static MaterializeBudget of(Long maxRows, Long maxBytes) {
        boolean rowsValid = maxRows != null && maxRows > 0;
        boolean bytesValid = maxBytes != null && maxBytes > 0;
        if (rowsValid && bytesValid) {
            return new MaterializeBudget(maxRows, maxBytes);
        }
        return new MaterializeBudget(rowsValid ? maxRows : DEFAULT.maxRows(),
                bytesValid ? maxBytes : DEFAULT.maxBytes());
    }

    /**
     * 按配置值装配预算：行数按原值，数据量按 MB 换算为字节；某项缺失或非正数时回退默认值
     *
     * @param maxRows    配置的行数上限，可空
     * @param maxBytesMb 配置的数据量上限（MB，支持小数），可空
     * @return 预算
     */
    public static MaterializeBudget ofMb(Long maxRows, Double maxBytesMb) {
        Long maxBytes = maxBytesMb == null || maxBytesMb <= 0
                ? null : Long.valueOf(Math.round(maxBytesMb * 1024D * 1024D));
        return of(maxRows, maxBytes);
    }

    /**
     * 单行粗略字节估算：按字段值类型取近似值
     *
     * @param row 行
     * @return 估算字节数
     */
    public static long estimateBytes(Row row) {
        long bytes = 16;
        for (Object value : row.values()) {
            if (value == null) {
                bytes += 4;
            } else if (value instanceof String s) {
                bytes += 40L + 2L * s.length();
            } else if (value instanceof byte[] b) {
                bytes += 16L + b.length;
            } else {
                bytes += 24;
            }
        }
        return bytes;
    }
}
