package com.openloom.core.domain.bizDesign;

import lombok.Data;

import java.util.List;

/**
 * 数据模型与数据库实际结构的差异（只读展示，不执行任何变更）
 */
@Data
public class ModelStructureDiffDTO {
    /**
     * 数据模型ID
     */
    private Long modelId;
    /**
     * 数据模型名称
     */
    private String modelName;
    /**
     * 物理表名或视图名
     */
    private String tableName;
    /**
     * 模型来源类型：table=物理表，dbView=数据库视图
     */
    private String sourceType;
    /**
     * 是否适用结构差异检查（外部只读模型不适用）
     */
    private boolean applicable;
    /**
     * 不适用原因（applicable=false 时给出）
     */
    private String inapplicableReason;
    /**
     * 物理对象是否存在（表或视图）
     */
    private boolean tableExists;
    /**
     * 是否需要同步（与模型列表红点同源判定）
     */
    private boolean needSync;
    /**
     * 是否为只读模型（系统平台表：只能通过「从表结构刷新」对齐字段配置）
     */
    private boolean readonlyModel;
    /**
     * 修复指引
     */
    private String actionHint;
    /**
     * 差异项清单（列/索引/视图/表）
     */
    private List<StructureDiffItemDTO> items;
    /**
     * 整体说明（如列类型元数据读取降级的提示）
     */
    private List<String> messages;
}
