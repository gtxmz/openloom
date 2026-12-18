package com.openloom.core.domain.role;

import com.easy.query.core.annotation.*;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.role.proxy.SysRoleBizPermEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 角色与业务数据权限关联表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_role_biz_perm", comment = "角色与业务数据权限关联表")
@TableIndex(name = "role_bizperm_roleid", fields = {"roleId"}, comment = "按角色加载业务数据权限")
@TableIndex(name = "role_bizperm_businessid", fields = {"businessId"}, comment = "按业务反查授权角色")
@TableIndex(name = "role_bizperm_compid", fields = {"compId"}, comment = "按公司检索授权记录")
@EasyAlias("roleBizPerm")
@EntityFileProxy
@FieldNameConstants
public class SysRoleBizPermEntity extends CompEntity implements ProxyEntityAvailable<SysRoleBizPermEntity , SysRoleBizPermEntityProxy> {
    /**
     * 角色ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "角色ID")
    private Long roleId;
    /**
     * 业务ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "业务ID")
    private Long businessId;
    /**
     * 权限点集合，逗号分隔，取值范围：page（列表）、get（详情）、start（发起）、flowEdit（编辑）、delete（删除）
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100,
            comment = "权限点集合，逗号分隔，取值范围：page（列表）、get（详情）、start（发起）、flowEdit（编辑）、delete（删除）")
    private String perms;
}
