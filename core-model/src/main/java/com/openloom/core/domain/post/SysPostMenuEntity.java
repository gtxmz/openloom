package com.openloom.core.domain.post;

import com.easy.query.core.annotation.*;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.menu.SysMenuEntity;
import com.openloom.core.domain.post.proxy.SysPostMenuEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 岗位与菜单关联表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_post_menu", comment = "岗位与菜单关联表")
@TableIndex(name = "post_menu_postid", fields = {"postId"}, comment = "按岗位加载菜单授权")
@TableIndex(name = "post_menu_menuid", fields = {"menuId"}, comment = "按菜单反查授权岗位")
@TableIndex(name = "post_menu_compid", fields = {"compId"}, comment = "按公司检索授权记录")
@EasyAlias("postMenu")
@EntityFileProxy
@FieldNameConstants
public class SysPostMenuEntity extends CompEntity implements ProxyEntityAvailable<SysPostMenuEntity , SysPostMenuEntityProxy> {
    /**
     * 岗位ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "岗位ID")
    private Long postId;
    /**
     * 岗位对象
     */
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.postId)
    private SysPostEntity post;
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
