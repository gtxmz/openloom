package com.openloom.core.kernel.dynamicTable;

/**
 * 方言的索引能力：建索引前的可行性判定与前端提示所需的静态事实，不与数据库交互
 * <p>
 * 上限数值取自各厂商公开文档，会随数据库版本、页大小、行格式、字符集与实例级初始化参数变化，
 * 无法在本项目内连库确认。故引入 {@code ddlTimeEnforced} 区分两类结论：
 * 确信建索引时必然失败的方言（当前只有 MySQL）置 true，超限直接拦；
 * 其余方言一律置 false，超限只给警告不拦，避免因估算偏差挡住本来能建成的索引。
 * 这样最坏情况等同于「不做长度判定」，不会比引入本能力前更糟。
 *
 * @param indexSupported    是否支持通用二级索引语法（false 时 {@link DynamicDatabase#createIndexSql} 返回 null）
 * @param metadataQueryable 是否能查到库中已有的索引清单（false 时索引比对只能给出未核对的 SQL）
 * @param maxIndexKeyBytes  单个索引键的字节上限（针对整个索引键而非单列）；类型本身无该限制时为 {@link Integer#MAX_VALUE}
 * @param ddlTimeEnforced   超上限是否确信会在建索引时报错：true=拦截，false=只警告
 * @param bytesPerChar      字符串列每字符占用的字节数（按该方言最常用的宽字符集保守取值，不查库中实际字符集）
 * @param note              数值口径说明，供管理员在前端看到判定的依据与不确定性
 */
public record IndexCapability(boolean indexSupported, boolean metadataQueryable, int maxIndexKeyBytes,
                              boolean ddlTimeEnforced, int bytesPerChar, String note) {
}
