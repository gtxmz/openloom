package com.openloom.core.domain.role;

import com.easy.query.core.annotation.*;
import com.easy.query.core.enums.RelationTypeEnum;
import com.easy.query.core.proxy.ProxyEntityAvailable;
import com.openloom.core.kernel.base.CompEntity;
import com.openloom.core.kernel.dynamicTable.BoolDefault;
import com.openloom.core.kernel.dynamicTable.DynamicColumnKind;
import com.openloom.core.kernel.dynamicTable.TableColumn;
import com.openloom.core.domain.menu.SysMenuEntity;
import com.openloom.core.domain.res.SysResEntity;
import com.openloom.core.domain.role.proxy.SysRoleEntityProxy;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.experimental.FieldNameConstants;

import java.util.List;

/**
 * 角色表
 */
@EqualsAndHashCode(callSuper = true)
@Data
@Table(value = "sys_role", comment = "角色表")
@TableIndex(name = "role_compid", fields = {"compId"}, comment = "按公司检索角色")
@TableIndex(name = "idx_role_comp_code", fields = {"compId", "code"}, comment = "租户内按编码定位角色")
@EasyAlias("role")
@EntityFileProxy
@FieldNameConstants
public class SysRoleEntity extends CompEntity implements ProxyEntityAvailable<SysRoleEntity , SysRoleEntityProxy> {
    /**
     * 角色编码
     */
    @TableColumn(kind = DynamicColumnKind.STRING, length = 20, comment = "角色编码", notNull = BoolDefault.TRUE)
    private String code;
    /**
     * 角色名称
     */
    @TableColumn(kind = DynamicColumnKind.STRING, comment = "角色名称", notNull = BoolDefault.TRUE)
    private String name;
    /**
     * 是否启用
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否启用", notNull = BoolDefault.TRUE)
    private Boolean enable;
    /**
     * 是否全局的（即所有人都有这个角色）
     */
    @TableColumn(kind = DynamicColumnKind.BOOLEAN, comment = "是否全局的（即所有人都有这个角色）", notNull = BoolDefault.TRUE)
    private Boolean global;
    /**
     * 排序值
     */
    @TableColumn(kind = DynamicColumnKind.INT, comment = "排序值", notNull = BoolDefault.TRUE)
    private Integer sort;
    /**
     * 备注
     */
    @TableColumn(kind = DynamicColumnKind.LONG_TEXT, comment = "备注")
    private String remark;
    /**
     * 菜单
     */
    @Navigate(value = RelationTypeEnum.ManyToMany,
            mappingClass = SysRoleMenuEntity.class,
            selfMappingProperty = SysRoleMenuEntity.Fields.roleId,
            targetMappingProperty = SysRoleMenuEntity.Fields.menuId)
    private List<SysMenuEntity> menus;
    /**
     * 资源
     */
    @Navigate(value = RelationTypeEnum.ManyToMany,
            mappingClass = SysRoleResEntity.class,
            selfMappingProperty = SysRoleResEntity.Fields.roleId,
            targetMappingProperty = SysRoleResEntity.Fields.resId)
    private List<SysResEntity> res;
}
