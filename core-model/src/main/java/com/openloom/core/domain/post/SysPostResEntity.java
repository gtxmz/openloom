package com.openloom.core.domain.post;

import com.easy.query.core.annotation.*;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.post.proxy.SysPostResEntityProxy;
import com.openloom.core.domain.res.SysResEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 岗位与资源关联表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_post_res", comment = "岗位与资源关联表")
@TableIndex(name = "post_res_postid", fields = {"postId"}, comment = "按岗位加载资源授权")
@TableIndex(name = "post_res_resid", fields = {"resId"}, comment = "按资源反查授权岗位")
@TableIndex(name = "post_res_compid", fields = {"compId"}, comment = "按公司检索授权记录")
@EasyAlias("postRes")
@EntityFileProxy
@FieldNameConstants
public class SysPostResEntity extends CompEntity implements ProxyEntityAvailable<SysPostResEntity , SysPostResEntityProxy> {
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
