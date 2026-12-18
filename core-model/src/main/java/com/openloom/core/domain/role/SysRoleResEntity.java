package com.openloom.core.domain.role;

import com.easy.query.core.annotation.*;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.res.SysResEntity;
import com.openloom.core.domain.role.proxy.SysRoleResEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 角色与资源关联表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_role_res", comment = "角色与资源关联表")
@TableIndex(name = "role_res_roleid", fields = {"roleId"}, comment = "按角色加载资源授权")
@TableIndex(name = "role_res_resid", fields = {"resId"}, comment = "按资源反查授权角色")
@TableIndex(name = "role_res_compid", fields = {"compId"}, comment = "按公司检索授权记录")
@EasyAlias("roleRes")
@EntityFileProxy
@FieldNameConstants
public class SysRoleResEntity extends CompEntity implements ProxyEntityAvailable<SysRoleResEntity , SysRoleResEntityProxy> {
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
     * 资源ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "资源ID")
    private Long resId;
    /**
     * 资源对象
     */
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.resId)
    private SysResEntity resource;
    /**
     * 是否包含该资源的所有下级
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否包含该资源的所有下级")
    private Boolean includeSub;
}
