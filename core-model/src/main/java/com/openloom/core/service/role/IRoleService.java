package com.openloom.core.service.role;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.core.domain.role.*;
import com.openloom.core.domain.user.SysUserDTO;

import java.util.Collection;
import java.util.List;

public interface IRoleService {
    /**
     * 查询所有角色（只含基础字段），不含与角色绑定的菜单、资源
     */
    List<SimpleSysRoleDTO> getSimpleList();

    /**
     * 查询所有角色，包含了与角色绑定的菜单、资源
     */
    List<SysRoleDTO> getList();

    /**
     * 根据参数查询角色列表，包含了与角色绑定的菜单、资源
     */
    List<SysRoleDTO> getList(RoleQuery query);

    /**
     * 根据角色id列表查询角色，不含与角色绑定的菜单、资源
     */
    List<SysRoleDTO> getListByIds(Collection<Long> ids);

    /**
     * 根据角色编号列表查询角色，不含与角色绑定的菜单、资源
     */
    List<SysRoleDTO> getListByCodes(List<String> codes);

    /**
     * 根据菜单id查询与之关联的角色列表
     */
    List<SysRoleDTO> getListByMenu(Long menuId);

    /**
     * 根据id列表删除角色
     */
    void delete(List<Long> ids);

    /**
     * 更新角色的状态
     */
    void changeState(RoleUpdate roleUpdateDTO);

    /**
     * 更新角色的是否通用角色字段
     */
    void changeGlobal(RoleUpdate roleUpdateDTO);

    /**
     * 新增或更新角色
     */
    void addOrUpdate(SysRoleDTO vo);

    /**
     * 根据角色id查询与之关联的用户列表
     */
    EasyPageResult<SysUserDTO> getUserPageList(RoleUserQuery query);

    /**
     * 根据角色id删除与之关联的用户列表
     */
    void deleteUsers(Long roleId, List<Long> userIds);

    /**
     * 根据角色id添加与之关联的用户列表
     */
    void addUsers(Long roleId, List<Long> userIds);
}
