package com.openloom.core.kernel.base;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.Navigate;
import com.easy.query.core.enums.RelationTypeEnum;
import com.openloom.core.domain.company.SysCompEntity;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 带公司/租户ID的基本实体类
 */
@EqualsAndHashCode(callSuper = true)
@Data
@FieldNameConstants
public abstract class CompEntity extends Entity {
    /**
     * 数据所属的公司/租户
     */
    @Column(comment = "公司/租户ID", nullable = false)
    @TableColumn(kind = DynamicColumnKind.ID, notNull = BoolDefault.TRUE)
    protected Long compId;
    /**
     * 公司/租户
     */
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.compId)
    protected SysCompEntity company;
}
