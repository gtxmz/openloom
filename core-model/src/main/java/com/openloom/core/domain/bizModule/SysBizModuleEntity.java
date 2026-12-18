package com.openloom.core.domain.bizModule;

import com.easy.query.core.annotation.Column;
import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizModule.proxy.SysBizModuleEntityProxy;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_biz_module", comment = "业务模块表")
@TableIndex(name = "idx_bm_name", fields = {"name"}, comment = "按模块名称检索")
@EasyAlias("bizModel")
@EntityFileProxy
@FieldNameConstants
public class SysBizModuleEntity extends Entity implements ProxyEntityAvailable<SysBizModuleEntity , SysBizModuleEntityProxy> {
    /**
     * 名称
     */
    @Column(comment = "名称", nullable = false)
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20)
    private String name;
    /**
     * 排序
     */
    @Column(comment = "排序", nullable = false)
    @TableColumn(kind = DynamicColumnKind.INT)
    private Integer sort;
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否系统内置模块（系统模块不可新增/编辑/删除）")
    private Boolean system;
}
