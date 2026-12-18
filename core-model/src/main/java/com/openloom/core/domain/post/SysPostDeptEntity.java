package com.openloom.core.domain.post;

import com.easy.query.core.annotation.*;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.dept.SysDeptEntity;
import com.openloom.core.domain.post.proxy.SysPostDeptEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 岗位与部门关联表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_post_dept", comment = "岗位与部门关联表")
@TableIndex(name = "post_dept_postid", fields = {"postId"}, comment = "按岗位加载关联部门")
@TableIndex(name = "post_dept_deptid", fields = {"deptId"}, comment = "按部门反查关联岗位")
@TableIndex(name = "post_dept_compid", fields = {"compId"}, comment = "按公司检索关联")
@EasyAlias("postDept")
@EntityFileProxy
@FieldNameConstants
public class SysPostDeptEntity extends CompEntity implements ProxyEntityAvailable<SysPostDeptEntity , SysPostDeptEntityProxy> {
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
     * 部门ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "部门ID")
    private Long deptId;
    /**
     * 部门对象
     */
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.deptId)
    private SysDeptEntity dept;
}
