package com.openloom.core.domain.dyapi;

import lombok.Data;

/**
 * 数据库表/视图元数据（表绑定选表与手写SQL 智能提示用）
 */
@Data
public class DyApiTableMeta {
    /**
     * 表名/视图名（数据库原始大小写）
     */
    private String name;
    /**
     * 表注释（无注释时为空串）
     */
    private String comment;
    /**
     * 表类型（TABLE=物理表；VIEW=视图）
     */
    private String tableType;
}
