package com.openloom.core.kernel.base;

import com.easy.query.core.annotation.Column;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 带公司/租户ID及版本号的基本实体类
 */
@EqualsAndHashCode(callSuper = true)
@Data
public abstract class VerCompEntity extends VerEntity {
    /**
     * 数据所属的公司
     */
    @Column(comment = "公司/租户ID", nullable = false)
    @TableColumn(kind = DynamicColumnKind.ID)
    protected Long compId;
}
