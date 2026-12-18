package com.openloom.core.domain.post;

import com.easy.query.core.annotation.*;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.post.proxy.SysPostRoleEntityProxy;
import com.openloom.core.domain.role.SysRoleEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 岗位与角色关联表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_post_role", comment = "岗位与角色关联表")
@TableIndex(name = "post_role_postid", fields = {"postId"}, comment = "按岗位加载角色授权")
@TableIndex(name = "post_role_roleid", fields = {"roleId"}, comment = "按角色反查授权岗位")
@TableIndex(name = "post_role_compid", fields = {"compId"}, comment = "按公司检索授权记录")
@EasyAlias("postRole")
@EntityFileProxy
@FieldNameConstants
public class SysPostRoleEntity extends CompEntity implements ProxyEntityAvailable<SysPostRoleEntity , SysPostRoleEntityProxy> {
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
     * 角色ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "角色ID")
    private Long roleId;
    /**
     * 角色对象
     */
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.roleId)
    private SysRoleEntity role;
}
