package com.openloom.core.domain.user;

import com.easy.query.core.annotation.EasyAlias;
import com.easy.query.core.annotation.EntityFileProxy;
import com.easy.query.core.annotation.Navigate;
import com.easy.query.core.annotation.Table;
import com.easy.query.core.annotation.TableIndex;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.role.SysRoleEntity;
import com.openloom.core.domain.user.proxy.SysUserRoleEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 用户与角色关联表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_user_role", comment = "用户与角色关联表")
@TableIndex(name = "user_role_userid", fields = {"userId"}, comment = "按用户加载已授权角色")
@TableIndex(name = "user_role_roleid", fields = {"roleId"}, comment = "按角色反查授权用户")
@TableIndex(name = "user_role_compid", fields = {"compId"}, comment = "按公司检索授权记录")
@EasyAlias("userRole")
@EntityFileProxy
@FieldNameConstants
public class SysUserRoleEntity extends CompEntity implements ProxyEntityAvailable<SysUserRoleEntity , SysUserRoleEntityProxy> {
    /**
     * 用户ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "用户ID")
    private Long userId;
    /**
     * 用户
     */
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.userId)
    private SysUserEntity user;
    /**
     * 角色ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "角色ID")
    private Long roleId;
    /**
     * 角色
     */
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.roleId)
    private SysRoleEntity role;
}
