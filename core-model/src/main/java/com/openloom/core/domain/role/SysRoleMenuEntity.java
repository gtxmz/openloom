package com.openloom.core.domain.role;

import com.easy.query.core.annotation.*;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.menu.SysMenuEntity;
import com.openloom.core.domain.role.proxy.SysRoleMenuEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 角色与菜单关联表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_role_menu", comment = "角色与菜单关联表")
@TableIndex(name = "role_menu_roleid", fields = {"roleId"}, comment = "按角色加载菜单授权")
@TableIndex(name = "role_menu_menuid", fields = {"menuId"}, comment = "按菜单反查授权角色")
@TableIndex(name = "role_menu_compid", fields = {"compId"}, comment = "按公司检索授权记录")
@EasyAlias("roleMenu")
@EntityFileProxy
@FieldNameConstants
public class SysRoleMenuEntity extends CompEntity implements ProxyEntityAvailable<SysRoleMenuEntity , SysRoleMenuEntityProxy> {
    /**
     * 角色ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "角色ID")
    private Long roleId;
    /**
     * 角色对象
     */
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.roleId)
    private SysRoleEntity role;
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
}
