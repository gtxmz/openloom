package com.openloom.core.domain.user;

import com.easy.query.core.annotation.*;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.menu.SysMenuEntity;
import com.openloom.core.domain.user.proxy.SysUserMenuEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 用户与菜单关联表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_user_menu", comment = "用户与菜单关联表")
@TableIndex(name = "user_menu_userid", fields = {"userId"}, comment = "按用户加载菜单授权")
@TableIndex(name = "user_menu_menuid", fields = {"menuId"}, comment = "按菜单反查授权用户")
@TableIndex(name = "user_menu_compid", fields = {"compId"}, comment = "按公司检索授权记录")
@EasyAlias("userMenu")
@EntityFileProxy
@FieldNameConstants
public class SysUserMenuEntity extends CompEntity implements ProxyEntityAvailable<SysUserMenuEntity, SysUserMenuEntityProxy> {
    /**
     * 用户ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "用户ID")
    private Long userId;
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.userId)
    private SysUserEntity user;
    /**
     * 菜单ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "菜单ID")
    private Long menuId;
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.menuId)
    private SysMenuEntity menu;
    /**
     * 是授予还是取消授权
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 10, comment = "是授予还是取消授权")
    private UserMenuType type;
}
