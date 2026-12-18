package com.openloom.core.domain.post;

import com.easy.query.core.annotation.*;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompTreeEntity;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.dept.SysDeptEntity;
import com.openloom.core.domain.menu.SysMenuEntity;
import com.openloom.core.domain.post.proxy.SysPostEntityProxy;
import com.openloom.common.utils.BeanUtils;
import com.openloom.core.domain.res.SysResEntity;
import com.openloom.core.domain.role.SysRoleEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.util.List;

/**
 * 岗位表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_post", comment = "岗位表")
@TableIndex(name = "post_compid", fields = {"compId"}, comment = "按公司检索岗位")
@TableIndex(name = "idx_post_comp_code", fields = {"compId", "code"}, comment = "租户内按编码定位岗位")
@EasyAlias("post")
@EntityFileProxy
@FieldNameConstants
public class SysPostEntity extends CompTreeEntity implements ProxyEntityAvailable<SysPostEntity, SysPostEntityProxy> {
    /**
     * 岗位编码
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "岗位编码", notNull = BoolDefault.TRUE)
    private String code;
    /**
     * 岗位类型
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 100, comment = "岗位类型", notNull = BoolDefault.TRUE)
    private PostType type;
    /**
     * 备注
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "备注")
    private String remark;
    /**
     * 部门
     */
    @Navigate(value = RelationTypeEnum.ManyToOne, targetProperty = SysPostDeptEntity.Fields.postId)
    private SysPostDeptEntity postDept;
    @Navigate(value = RelationTypeEnum.ManyToOne, directMapping = {Fields.postDept,Fields.dept})
    private SysDeptEntity dept;
    /**
     * 菜单
     */
    @Navigate(value = RelationTypeEnum.ManyToMany,
            mappingClass = SysPostMenuEntity.class,
            selfMappingProperty = SysPostMenuEntity.Fields.postId,
            targetMappingProperty = SysPostMenuEntity.Fields.menuId)
    private List<SysMenuEntity> menus;
    /**
     * 资源
     */
    @Navigate(value = RelationTypeEnum.ManyToMany,
            mappingClass = SysPostResEntity.class,
            selfMappingProperty = SysPostResEntity.Fields.postId,
            targetMappingProperty = SysPostResEntity.Fields.resId)
    private List<SysResEntity> res;
    /**
     * 角色
     */
    @Navigate(value = RelationTypeEnum.ManyToMany,
            mappingClass = SysPostRoleEntity.class,
            selfMappingProperty = SysPostRoleEntity.Fields.postId,
            targetMappingProperty = SysPostRoleEntity.Fields.roleId)
    private List<SysRoleEntity> roles;

    public SysPostDTO toVo() {
        return BeanUtils.copyProperties(this, SysPostDTO.class);
    }
}
