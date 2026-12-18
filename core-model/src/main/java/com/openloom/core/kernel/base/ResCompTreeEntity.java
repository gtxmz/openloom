package com.openloom.core.kernel.base;

import com.easy.query.core.annotation.Column;
import com.openloom.common.domain.ITreeEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 带公司/租户ID、资源ID的树形结构实体类
 */
@EqualsAndHashCode(callSuper = true)
@Data
public abstract class ResCompTreeEntity extends ResCompEntity implements ITreeEntity {
    /**
     * 名称
     */
    @Column(comment = "名称", nullable = false)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 255)
    protected String name;
    /**
     * 上级ID
     */
    @Column(comment = "上级ID")
    @TableColumn(kind = DynamicColumnKind.ID)
    protected Long parentId;
    /**
     * 排序
     */
    @Column(comment = "排序", nullable = false)
    @TableColumn(kind = DynamicColumnKind.INT)
    protected Integer sort;
    /**
     * 祖级列表
     */
    @Column(comment = "祖籍列表")
    @TableColumn(kind = DynamicColumnKind.STRING, length = 210)
    protected String ancestors;
    /**
     * 是否启用
     */
    @Column(comment = "是否启用", nullable = false)
    @TableColumn(kind = DynamicColumnKind.BOOLEAN)
    protected Boolean enable;
}
