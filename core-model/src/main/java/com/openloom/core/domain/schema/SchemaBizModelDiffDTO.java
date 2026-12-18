package com.openloom.core.domain.schema;

import lombok.Data;

/**
 * 低代码数据模型表结构同步状态（本页只展示与跳转，执行入口在数据模型设计页）
 */
@Data
public class SchemaBizModelDiffDTO {
    /**
     * 模型ID
     */
    private Long modelId;
    /**
     * 所属业务ID（跳转设计页用）
     */
    private Long businessId;
    /**
     * 模型名称
     */
    private String name;
    /**
     * 数据库表名
     */
    private String code;
    /**
     * 数据来源：table 物理表 / dbView 数据库视图
     */
    private String sourceType;
    /**
     * 是否导入自平台系统表（只读结构模型）
     */
    private Boolean sysTable;
    /**
     * 表结构是否需要同步
     */
    private boolean needSync;
}
