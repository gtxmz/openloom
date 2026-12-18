package com.openloom.core.kernel.base;

import com.easy.query.core.annotation.Column;
import com.openloom.core.annotation.ResId;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;

@EqualsAndHashCode(callSuper = true)
@Data
public abstract class VerResCompEntity extends VerCompEntity{
    /**
     * 数据关联的资源
     */
    @Column(comment = "资源ID", nullable = false)
    @ResId
    @TableColumn(kind = DynamicColumnKind.ID)
    protected Long resId;
}
