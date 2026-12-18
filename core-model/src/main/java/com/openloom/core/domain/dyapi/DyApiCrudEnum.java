package com.openloom.core.domain.dyapi;

/**
 * 表绑定接口的 CRUD 操作类型（一个操作一条接口记录，各自 path/权限）
 */
public enum DyApiCrudEnum {
    /**
     * 列表查询（分页+等值条件过滤+排序）
     */
    LIST,
    /**
     * 单条详情（按 id 查询）
     */
    DETAIL,
    /**
     * 新增（body JSON 按表列白名单过滤后写入）
     */
    ADD,
    /**
     * 修改（按 id 定位，只更新传入的列）
     */
    UPDATE,
    /**
     * 删除（表中存在逻辑删除列时自动逻辑删，否则物理删）
     */
    DELETE
}
