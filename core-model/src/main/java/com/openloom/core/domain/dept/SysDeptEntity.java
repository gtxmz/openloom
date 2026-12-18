package com.openloom.core.domain.dept;

import com.easy.query.core.annotation.*;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompTreeEntity;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.dept.proxy.SysDeptEntityProxy;
import com.openloom.core.domain.menu.SysMenuEntity;
import com.openloom.core.domain.res.SysResEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.util.List;

/**
 * 部门表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_dept", comment = "部门表")
@TableIndex(name = "comp_dept", fields = {"compId"}, comment = "按公司检索部门")
@TableIndex(name = "idx_dept_comp_code", fields = {"compId", "code"}, comment = "租户内按编码定位部门")
@EasyAlias("dept")
@EntityFileProxy
@FieldNameConstants
public class SysDeptEntity extends CompTreeEntity implements ProxyEntityAvailable<SysDeptEntity, SysDeptEntityProxy> {
    /**
     * 部门编码
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "部门编码", notNull = BoolDefault.TRUE)
    private String code;
    /**
     * 部门主管ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "部门主管ID")
    private Long leader;
    /**
     * 部门类型
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "部门类型", notNull = BoolDefault.TRUE)
    private DeptType type;
    /**
     * 菜单
     */
    @Navigate(value = RelationTypeEnum.ManyToMany,
            mappingClass = SysDeptMenuEntity.class,
            selfMappingProperty = SysDeptMenuEntity.Fields.deptId,
            targetMappingProperty = SysDeptMenuEntity.Fields.menuId)
    private List<SysMenuEntity> menus;
    /**
     * 资源
     */
    @Navigate(value = RelationTypeEnum.ManyToMany,
            mappingClass = SysDeptResEntity.class,
            selfMappingProperty = SysDeptResEntity.Fields.deptId,
            targetMappingProperty = SysDeptResEntity.Fields.resId)
    private List<SysResEntity> res;
}
