package com.openloom.core.controller.role;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.annotation.Log;
import com.openloom.core.annotation.auth.AuthPerm;
import com.openloom.core.constant.Perms;
import com.openloom.core.kernel.common.ApiResult;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.domain.role.RoleQuery;
import com.openloom.core.domain.role.RoleUpdate;
import com.openloom.core.domain.role.RoleUserQuery;
import com.openloom.core.domain.role.SysRoleDTO;
import com.openloom.core.domain.user.SysUserDTO;
import com.openloom.core.service.bizModule.IBizModelService;
import com.openloom.core.service.role.IRoleService;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.*;
import org.noear.solon.validation.annotation.Valid;

import java.util.List;

@Controller
@Mapping("/role")
@Post
@Valid
@XSlf4j
public class RoleController {
    @Inject
    private IRoleService roleService;
    @Inject
    private IBizModelService bizModelService;

    @Mapping("/simpleList")
    public Object simpleList() {
        return roleService.getSimpleList();
    }

    /**
     * 查询模块-业务列表（模块平铺），供角色业务权限配置选择使用
     */
    @Mapping("/bizPermList")
    @AuthPerm(Perms.ROLE_EDIT)
    public Object bizPermList() {
        return bizModelService.getModelBusinessList();
    }

    @Mapping("/list")
    @AuthPerm(Perms.ROLE_LIST)
    public Object list(@Body RoleQuery query) {
        return roleService.getList(query);
    }

    /**
     * 批量删除角色
     *
     * @param ids 角色ID列表
     */
    @Mapping("/delete")
    @AuthPerm(Perms.ROLE_DELETE)
    @Log(module = "角色管理", businessType = BusinessType.DELETE)
    public Object delete(@Body List<Long> ids) {
        AssertUtils.notEmpty(ids, "id列表不应为空！");
        roleService.delete(ids);
        return ApiResult.ok();
    }

    /**
     * 更新角色状态
     *
     * @param roleUpdateDTO 角色更新信息
     */
    @Mapping("/changeStatus")
    @AuthPerm(Perms.ROLE_EDIT)
    @Log(module = "角色管理", businessType = BusinessType.UPDATE)
    public Object changeStatus(@Body RoleUpdate roleUpdateDTO) {
        roleService.changeState(roleUpdateDTO);
        return ApiResult.ok();
    }

    /**
     * 更新是否通用角色
     *
     * @param dto 角色更新信息
     */
    @Mapping("/changeGlobal")
    @AuthPerm(Perms.ROLE_EDIT)
    @Log(module = "角色管理", businessType = BusinessType.UPDATE)
    public Object changeGlobal(@Body RoleUpdate dto) {
        roleService.changeGlobal(dto);
        return ApiResult.ok();
    }

    @Mapping("/addOrUpdate")
    @AuthPerm(Perms.ROLE_EDIT)
    @Log(module = "角色管理", businessType = BusinessType.ADD_OR_UPDATE)
    public Object addOrUpdate(@Body SysRoleDTO dto) {
        roleService.addOrUpdate(dto);
        return ApiResult.ok();
    }

    @Mapping("/getUserList")
    @AuthPerm(Perms.ROLE_EDIT)
    public EasyPageResult<SysUserDTO> getUserListById(RoleUserQuery query) {
        return roleService.getUserPageList(query);
    }

    @Mapping("/deleteUsers")
    @AuthPerm(Perms.ROLE_EDIT)
    @Log(module = "角色管理-用户", businessType = BusinessType.DELETE)
    public void deleteUsers(Long roleId, List<Long> userIds) {
        roleService.deleteUsers(roleId,userIds);
    }

    @Mapping("/addUsers")
    @AuthPerm(Perms.ROLE_EDIT)
    @Log(module = "角色管理-用户", businessType = BusinessType.ADD)
    public void addUsers(Long roleId, List<Long> userIds) {
        roleService.addUsers(roleId,userIds);
    }
}
