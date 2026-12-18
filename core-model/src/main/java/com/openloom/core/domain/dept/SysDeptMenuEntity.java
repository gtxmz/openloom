package com.openloom.core.domain.dept;

import com.easy.query.core.annotation.*;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.dept.proxy.SysDeptMenuEntityProxy;
import com.openloom.core.domain.menu.SysMenuEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 部门与菜单关联表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_dept_menu", comment = "部门与菜单关联表")
@TableIndex(name = "dept_menu_deptid", fields = {"deptId"}, comment = "按部门加载菜单授权")
@TableIndex(name = "dept_menu_menuid", fields = {"menuId"}, comment = "按菜单反查授权部门")
@TableIndex(name = "dept_menu_compid", fields = {"compId"}, comment = "按公司检索授权记录")
@EasyAlias("deptMenu")
@EntityFileProxy
@FieldNameConstants
public class SysDeptMenuEntity extends CompEntity implements ProxyEntityAvailable<SysDeptMenuEntity , SysDeptMenuEntityProxy> {
    /**
     * 部门ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "部门ID")
    private Long deptId;
    /**
     * 部门对象
     */
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.deptId)
    private SysDeptEntity dept;
    /**
     * 菜单ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "菜单ID")
    private Long menuId;
    /**
     * 菜单对象
     */
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.menuId)
    private SysMenuEntity menu;
    /**
     * 下级部门是否能继承与该菜单的关联
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "下级部门是否能继承与该菜单的关联")
    private Boolean inherit;
}
