package com.openloom.core.service.schema;

import com.easy.query.api.proxy.client.EasyEntityQuery;

/**
 * 实体表结构同步入口：判存、建表、补列、补索引、补主键。
 * <p>供日志/启动同步等基础设施模块跨模块调用，实现留在结构域（静态门面委派）。</p>
 */
public interface IDynamicTableSync {
    /**
     * 判断实体对应表是否存在
     *
     * @param db         查询入口
     * @param entityType 实体类型
     * @return 存在返回 true
     */
    boolean exists(EasyEntityQuery db, Class<?> entityType);

    /**
     * 同步实体表列（缺失列补齐）
     *
     * @param db         查询入口
     * @param entityType 实体类型
     */
    void syncColumns(EasyEntityQuery db, Class<?> entityType);

    /**
     * 同步实体表索引
     *
     * @param db         查询入口
     * @param entityType 实体类型
     */
    void syncIndexes(EasyEntityQuery db, Class<?> entityType);

    /**
     * 同步实体表主键
     *
     * @param db         查询入口
     * @param entityType 实体类型
     * @return 主键索引名（无需同步时返回空串）
     */
    String syncPrimaryKey(EasyEntityQuery db, Class<?> entityType);

    /**
     * 按实体定义建表
     *
     * @param db         查询入口
     * @param entityType 实体类型
     */
    void createTable(EasyEntityQuery db, Class<?> entityType);
}
