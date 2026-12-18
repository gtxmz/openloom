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
import com.openloom.core.domain.res.SysResEntity;
import com.openloom.core.domain.user.proxy.SysUserResEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 用户与资源关联表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_user_res", comment = "用户与资源关联表")
@TableIndex(name = "user_res_userid", fields = {"userId"}, comment = "按用户加载资源授权")
@TableIndex(name = "user_res_resid", fields = {"resId"}, comment = "按资源反查授权用户")
@TableIndex(name = "user_res_compid", fields = {"compId"}, comment = "按公司检索授权记录")
@EasyAlias("userRes")
@EntityFileProxy
@FieldNameConstants
public class SysUserResEntity extends CompEntity implements ProxyEntityAvailable<SysUserResEntity, SysUserResEntityProxy> {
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
     * 资源ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "资源ID")
    private Long resId;
    /**
     * 资源
     */
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.resId)
    private SysResEntity resource;
    /**
     * 是否包含该资源的所有下级
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否包含该资源的所有下级")
    private Boolean includeSub;
    /**
     * 类型，是禁用还是授予
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 10, comment = "类型，是禁用还是授予")
    private UserResType type;
}
