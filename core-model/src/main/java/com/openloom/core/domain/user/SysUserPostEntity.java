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
import com.openloom.core.domain.post.SysPostEntity;
import com.openloom.core.domain.user.proxy.SysUserPostEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

/**
 * 用户与岗位关联表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_user_post", comment = "用户与岗位关联表")
@TableIndex(name = "userid", fields = {"userId"}, comment = "按用户加载岗位")
@TableIndex(name = "postid", fields = {"postId"}, comment = "按岗位反查用户")
@TableIndex(name = "user_post_compid", fields = {"compId"}, comment = "按公司检索关联")
@EasyAlias("userPost")
@EntityFileProxy
@FieldNameConstants
public class SysUserPostEntity extends CompEntity implements ProxyEntityAvailable<SysUserPostEntity , SysUserPostEntityProxy> {
    /**
     * 用户ID
     */
    @TableColumn(kind = DynamicColumnKind.ID, comment = "用户ID")
    private Long userId;
    @Navigate(value = RelationTypeEnum.ManyToOne, selfProperty = Fields.userId)
    private SysUserEntity user;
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
     * 是否主岗位，一个人只能有一个主岗位
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否主岗位，一个人只能有一个主岗位")
    private Boolean mainPost;
}
