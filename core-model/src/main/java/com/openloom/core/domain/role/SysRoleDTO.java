package com.openloom.core.domain.role;

import com.easy.query.core.annotation.ColumnIgnore;
import com.openloom.common.utils.BeanUtils;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.noear.solon.validation.annotation.NotNull;

import java.util.List;

@EqualsAndHashCode(callSuper = true)
@Data
public class SysRoleDTO extends SimpleSysRoleDTO {
    /**
     * 是否启用
     */
    @NotNull(message = "状态不能为空")
    private Boolean enable;
    /**
     * 排序值
     */
    @NotNull(message = "排序值不能为空")
    private Integer sort;
    /**
     * 备注
     */
    private String remark;
    /**
     * 角色关联的菜单ID列表
     */
    @ColumnIgnore
    private List<Long> menuList;
    /**
     * 角色所对应的的所有资源ID列表
     */
    @ColumnIgnore
    private List<Long> resList;
    /**
     * 该角色勾选了包含下级的资源ID列表
     */
    @ColumnIgnore
    private List<Long> resIncludeSubList;
    /**
     * 角色业务权限列表
     */
    @ColumnIgnore
    private List<RoleBizPermDTO> bizPermList;
    public SysRoleEntity toEntity() {
        return BeanUtils.copyProperties(this, SysRoleEntity.class);
    }
}
