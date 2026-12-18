package com.openloom.core.domain.bizDesign;

import lombok.Data;

/**
 * 数据模型的物理表同步状态（模型列表标记「未同步」用）
 */
@Data
public class ModelSyncStateDTO {
    /**
     * 数据模型ID
     */
    private Long modelId;
    /**
     * 物理表名
     */
    private String tableName;
    /**
     * 物理表是否已存在（false=定义已保存但尚未同步建表）
     */
    private boolean tableExists;
    /**
     * 是否存在未同步变更（true=表未建/缺列/孤儿列/列类型差异，模型列表与同步按钮红点口径）
     */
    private boolean needSync;
}
