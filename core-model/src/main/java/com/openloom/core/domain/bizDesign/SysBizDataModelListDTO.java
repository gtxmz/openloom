package com.openloom.core.domain.bizDesign;

import lombok.Data;

/**
 * {@link SysBizDataModelEntity} 全量总览场景的轻量列表 DTO（不含 viewConfig/viewSql 等长文本字段，按需裁剪查询列）
 */
@Data
public class SysBizDataModelListDTO {
    /**
     * 模型ID
     */
    private Long id;
    /**
     * 所属业务ID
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
     * 模型类型：main主表 sub子表
     */
    private String modelType;
    /**
     * 数据来源：table 物理表（默认，空视为 table）/ dbView 数据库视图
     */
    private String sourceType;
    /**
     * 是否导入自系统平台表（sys_ 前缀）
     */
    private Boolean sysTable;
}
