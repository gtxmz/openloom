package com.openloom.core.domain.dept;

import com.easy.query.core.annotation.*;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.dept.proxy.SysDeptResEntityProxy;
import com.openloom.core.domain.res.SysResEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 部门与资源关联表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_dept_res", comment = "部门与资源关联表")
@TableIndex(name = "dept_res_deptid", fields = {"deptId"}, comment = "按部门加载资源授权")
@TableIndex(name = "dept_res_resid", fields = {"resId"}, comment = "按资源反查授权部门")
@TableIndex(name = "dept_res_compid", fields = {"compId"}, comment = "按公司检索授权记录")
@EasyAlias("deptRes")
@EntityFileProxy
@FieldNameConstants
public class SysDeptResEntity extends CompEntity implements ProxyEntityAvailable<SysDeptResEntity , SysDeptResEntityProxy> {
    /**
     * 部门ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "部门ID")
    Long deptId;
    /**
     * 部门对象
     */
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.deptId)
    private SysDeptEntity dept;
    /**
     * 资源ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "资源ID")
    Long resId;
    /**
     * 部门对象
     */
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.resId)
    private SysResEntity resource;
    /**
     * 是否包含该资源的所有下级
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否包含该资源的所有下级")
    Boolean includeSub;
    /**
     * 下级部门是否可以继承该资源权限
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "下级部门是否可以继承该资源权限")
    Boolean inherit;
}
