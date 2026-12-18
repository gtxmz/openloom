package com.openloom.core.service.impl.role;

import com.easy.query.core.api.pagination.EasyPageResult;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.LockKey;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.core.kernel.common.TableSort;
import com.openloom.core.domain.post.SysPostRoleEntity;
import com.openloom.core.domain.role.*;
import com.openloom.core.domain.role.proxy.SysRoleEntityProxy;
import com.openloom.core.domain.user.SysUserDTO;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.domain.user.SysUserRoleEntity;
import com.openloom.core.event.role.RoleEvent;
import com.openloom.core.event.user.UserRoleEvent;
import com.openloom.core.service.BaseService;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.service.role.IRoleService;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import com.openloom.common.utils.IdUtils;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

@Component
@Valid
public class RoleService extends BaseService<SysRoleEntity, SysRoleEntityProxy> implements IRoleService, TableSyncProvider {
    @Inject
    protected IEventBusService eventBusService;
    protected final String businessName = "角色";
    protected final String userRoleBusinessName = "用户与角色关联";

    /**
     * 查询所有角色（只含基础字段），不含与角色绑定的菜单、资源
     */
    @Override
    public List<SimpleSysRoleDTO> getSimpleList() {
        return query(role -> role.enable().eq(true))
                .orderBy(role -> role.sort().asc())
                .select(SimpleSysRoleDTO.class).toList();
    }

    /**
     * 查询所有角色，包含了与角色绑定的菜单、资源
     */
    @Override
    public List<SysRoleDTO> getList() {
        return getList(null);
    }

    /**
     * 根据参数查询角色列表，包含了与角色绑定的菜单、资源
     */
    @Override
    public List<SysRoleDTO> getList(@Validated RoleQuery query) {
        query = query == null ? new RoleQuery() : query;
        if (query.getSortParam() == null) {
            TableSort sort = new TableSort();
            sort.setAsc(true);
            sort.setProp("sort");
            query.setSortParam(sort);
        }
        RoleQuery finalQuery = query;
        var roleList = query(role -> {
            role.code().like(finalQuery.getCode());
            role.name().like(finalQuery.getName());
            role.global().eq(finalQuery.getGlobal());
            role.enable().eq(finalQuery.getEnable());
        }).orderByObject(query.getSortParam())
                .select(SysRoleDTO.class).toList();
        var roleMenuList = db.queryable(SysRoleMenuEntity.class)
                .where(roleMenu -> roleMenu.roleId().in(roleList.stream().map(SimpleSysRoleDTO::getId).toList()))
                .toList();
        var roleResList = db.queryable(SysRoleResEntity.class)
                .where(roleRes -> roleRes.roleId().in(roleList.stream().map(SimpleSysRoleDTO::getId).toList()))
                .toList();
        var roleBizPermList = db.queryable(SysRoleBizPermEntity.class)
                .where(roleBizPerm -> roleBizPerm.roleId().in(roleList.stream().map(SimpleSysRoleDTO::getId).toList()))
                .toList();
        roleList.forEach(role -> {
            role.setMenuList(roleMenuList.stream().filter(i -> i.getRoleId().equals(role.getId()))
                    .map(SysRoleMenuEntity::getMenuId).toList());
            role.setResList(roleResList.stream().filter(i -> i.getRoleId().equals(role.getId()))
                    .map(SysRoleResEntity::getResId).toList());
            role.setResIncludeSubList(roleResList.stream().filter(i -> i.getRoleId().equals(role.getId()) && i.getIncludeSub())
                    .map(SysRoleResEntity::getResId).toList());
            role.setBizPermList(roleBizPermList.stream().filter(i -> i.getRoleId().equals(role.getId()))
                    .map(i -> {
                        var bizPerm = new RoleBizPermDTO();
                        bizPerm.setBusinessId(i.getBusinessId());
                        bizPerm.setPerms(Arrays.asList(i.getPerms().split(",")));
                        return bizPerm;
                    }).toList());
        });
        return roleList;
    }

    /**
     * 根据角色id列表查询角色，不含与角色绑定的菜单、资源
     */
    @Override
    public List<SysRoleDTO> getListByIds(Collection<Long> ids) {
        if (ListUtils.isEmpty(ids)) {
            return new ArrayList<>();
        }
        return query(role -> role.id().in(ids)).select(SysRoleDTO.class).toList();
    }

    /**
     * 根据角色编号列表查询角色，不含与角色绑定的菜单、资源
     */
    @Override
    public List<SysRoleDTO> getListByCodes(List<String> codes) {
        if (codes == null || codes.isEmpty()) {
            return new ArrayList<>();
        }
        return query(role -> role.code().in(codes)).select(SysRoleDTO.class).toList();
    }

    /**
     * 根据菜单id查询与之关联的角色列表
     */
    @Override
    public List<SysRoleDTO> getListByMenu(Long menuId) {
        if (menuId == null) {
            return List.of();
        }
        return query(role -> role.menus()
                .any(menu -> menu.id().eq(menuId)))
                .select(SysRoleDTO.class).toList();
    }

    /**
     * 根据id列表删除角色
     */
    @Override
    @Lock(value = LockKey.ROLE_EDIT, name = businessName)
    @Transaction
    public void delete(List<Long> ids) {
        if (ListUtils.isNotEmpty(ids)) {
            deleteByIds(ids);
            //删除这些角色ID与菜单的关联关系
            db.deletable(SysRoleMenuEntity.class).where(roleMenu -> roleMenu.roleId().in(ids)).executeRows();
            //删除这些角色ID与资源的关联关系
            db.deletable(SysRoleResEntity.class).where(roleRes -> roleRes.roleId().in(ids)).executeRows();
            //删除人员与这些ID的关联关系
            db.deletable(SysUserRoleEntity.class).where(userRole -> userRole.roleId().in(ids)).executeRows();
            //删除岗位与这些ID的关联关系
            db.deletable(SysPostRoleEntity.class).where(postRole -> postRole.roleId().in(ids)).executeRows();
            //删除角色与业务的授权关系
            db.deletable(SysRoleBizPermEntity.class).where(roleBizPerm -> roleBizPerm.roleId().in(ids)).executeRows();
            afterTranCommit(() -> ids.forEach(id -> eventBusService.publishAsync(new RoleEvent(BusinessType.DELETE, id))));
        }
    }

    /**
     * 更新角色的状态
     */
    @Override
    @Lock(value = LockKey.ROLE_EDIT, name = businessName)
    public void changeState(@Validated @NotNull(message = "参数不能null") RoleUpdate roleUpdateDTO) {
        if (roleUpdateDTO.getEnable() == null) {
            throw new ArgumentException("状态不能为空");
        }
        Long id = roleUpdateDTO.getId();
        updatable(role -> role.id().eq(id))
                .setColumns(role -> role.enable().set(roleUpdateDTO.getEnable()))
                .executeRows();
        eventBusService.publishAsync(new RoleEvent(BusinessType.UPDATE, id));
    }

    /**
     * 更新角色的是否通用角色字段
     */
    @Override
    @Lock(value = LockKey.ROLE_EDIT, name = businessName)
    public void changeGlobal(@Validated @NotNull(message = "参数不能null") RoleUpdate roleUpdateDTO) {
        if (roleUpdateDTO.getGlobal() == null) {
            throw new ArgumentException("[是否通用角色]不能为空");
        }
        updatable(role -> role.id().eq(roleUpdateDTO.getId()))
                .setColumns(role -> role.global().set(roleUpdateDTO.getGlobal()))
                .executeRows();
        eventBusService.publishAsync(new RoleEvent(BusinessType.UPDATE, roleUpdateDTO.getId()));
    }

    /**
     * 新增或更新角色
     */
    @Override
    @Lock(value = LockKey.ROLE_EDIT, name = businessName)
    @Transaction//因为要操作多个表，开启事务，异常时统一回滚
    public void addOrUpdate(@Validated SysRoleDTO dto) {
        AssertUtils.notNull(dto, "参数不能为空");
        if (dto.getResIncludeSubList() == null) {
            dto.setResIncludeSubList(new ArrayList<>());
        }
        if (dto.getId() == null) {
            //region 新增
            if (query(role -> role.code().eq(dto.getCode())).any()) {
                throw new ArgumentException("角色编号[" + dto.getCode() + "]已存在");
            }
            if (query(role -> role.name().eq(dto.getName())).any()) {
                throw new ArgumentException("角色名称[" + dto.getName() + "]已存在");
            }
            dto.setId(IdUtils.getId());
            insert(dto.toEntity());
            if (ListUtils.isNotEmpty(dto.getMenuList())) {//角色绑定的菜单不为空
                //构建要新增的角色与菜单关联关系的数组
                List<SysRoleMenuEntity> roleMenuEntities = new ArrayList<>();
                //遍历用户选择的菜单列表，构建角色与菜单关联关系列表
                dto.getMenuList().forEach(menuId -> {
                    SysRoleMenuEntity roleMenuEntity = new SysRoleMenuEntity();
                    roleMenuEntity.setRoleId(dto.getId());
                    roleMenuEntity.setMenuId(menuId);
                    roleMenuEntity.setId(IdUtils.getId());
                    roleMenuEntities.add(roleMenuEntity);
                });
                //批量写入数据库，比在forEach里单条循环写入性能更好
                db.insertable(roleMenuEntities).batch().executeRows();
            }
            if (ListUtils.isNotEmpty(dto.getResList())) {//角色绑定的资源不为空
                //构建要新增的角色与资源关联关系的数组
                List<SysRoleResEntity> roleResEntities = new ArrayList<>();
                //遍历用户选择的资源列表，构建角色与资源关联关系列表
                dto.getResList().forEach(resId -> {
                    SysRoleResEntity roleResEntity = new SysRoleResEntity();
                    roleResEntity.setRoleId(dto.getId());
                    roleResEntity.setResId(resId);
                    roleResEntity.setId(IdUtils.getId());
                    roleResEntity.setIncludeSub(dto.getResIncludeSubList().contains(resId));
                    roleResEntities.add(roleResEntity);
                });
                //批量写入数据库
                db.insertable(roleResEntities).batch().executeRows();
            }
            if (ListUtils.isNotEmpty(dto.getBizPermList())) {//角色绑定的业务权限不为空
                //批量写入数据库
                db.insertable(bizPermListToEntities(dto.getId(), dto.getBizPermList())).batch().executeRows();
            }
            afterTranCommit(() -> eventBusService.publishAsync(new RoleEvent(BusinessType.UPDATE, dto.getId())));
            //endregion
        } else {
            //region 更新
            var roleEntity = queryById(dto.getId());
            if (roleEntity == null) {
                throw new ArgumentException("角色ID[" + dto.getId() + "]不存在");
            }
            //角色编号被工作流等配置按业务键引用，创建后不允许修改
            if (!java.util.Objects.equals(roleEntity.getCode(), dto.getCode())) {
                throw new ArgumentException("角色编号创建后不允许修改");
            }
            if (!roleEntity.getName().equals(dto.getName()) && query(role -> role.name().eq(dto.getName())).any()) {
                throw new ArgumentException("角色名称[" + dto.getName() + "]已存在");
            }
            //更新角色信息
            update(dto.toEntity());
            //region 菜单关联处理
            //查询当前系统中该角色与菜单的关联关系列表
            var roleMenuList = db.queryable(SysRoleMenuEntity.class)
                    .where(roleMenu -> roleMenu.roleId().eq(dto.getId())).toList();
            //要新增的角色与菜单关联关系列表
            List<SysRoleMenuEntity> roleMenuAddList = new ArrayList<>();
            //要删除的角色与菜单关联关系ID列表
            List<Long> roleMenuDelList = new ArrayList<>();
            if (dto.getMenuList() == null) {//确保后面对数组的操作不会NPE
                dto.setMenuList(new ArrayList<>());
            }
            //遍历用户选择的菜单，如果系统中没有这个菜单与当前角色的关联关系则加入到新增列表
            dto.getMenuList().forEach(menuId -> {
                if (roleMenuList.stream().noneMatch(i -> i.getMenuId().equals(menuId))) {
                    var roleMenuEntity = new SysRoleMenuEntity();
                    roleMenuEntity.setRoleId(dto.getId());
                    roleMenuEntity.setMenuId(menuId);
                    roleMenuEntity.setId(IdUtils.getId());
                    roleMenuAddList.add(roleMenuEntity);
                }
            });
            //遍历当前系统中的角色与菜单关联关系，如果该关联关系中的菜单没有被用户选择，则加入到删除列表
            roleMenuList.forEach(roleMenu -> {
                if (!dto.getMenuList().contains(roleMenu.getMenuId())) {
                    roleMenuDelList.add(roleMenu.getId());
                }
            });
            //批量新增角色与菜单关联列表
            if (!roleMenuAddList.isEmpty()) {
                db.insertable(roleMenuAddList).batch().executeRows();
            }
            //批量删除角色与菜单关联列表
            if (!roleMenuDelList.isEmpty()) {
                db.deletable(SysRoleMenuEntity.class)
                        .where(roleMenu -> roleMenu.id().in(roleMenuDelList))
                        .executeRows();
            }
            //endregion
            //region 资源关联处理
            //查询当前系统中该角色与资源的关联关系列表
            var roleResList = db.queryable(SysRoleResEntity.class)
                    .where(roleMenu -> roleMenu.roleId().eq(dto.getId())).toList();
            //要新增的角色与资源关联关系列表
            List<SysRoleResEntity> roleResAddList = new ArrayList<>();
            //要更新的角色与资源关联关系列表
            List<SysRoleResEntity> roleResUpdateList = new ArrayList<>();
            //要删除的角色与资源关联关系ID列表
            List<Long> roleResDelList = new ArrayList<>();
            if (dto.getResList() == null) {//确保后面对数组的操作不会NPE
                dto.setResList(new ArrayList<>());
            }
            //遍历用户选择的资源，判断是否要新增或更新与角色的关联关系
            dto.getResList().forEach(resId -> {
                var oldRoleResEntity = roleResList.stream().filter(i -> i.getResId().equals(resId)).findFirst().orElse(null);
                if (oldRoleResEntity == null) {//数据库中没有当前角色与当前资源的关联关系则为新增
                    var roleResEntity = new SysRoleResEntity();
                    roleResEntity.setRoleId(dto.getId());
                    roleResEntity.setResId(resId);
                    roleResEntity.setId(IdUtils.getId());
                    roleResEntity.setIncludeSub(dto.getResIncludeSubList().contains(resId));
                    roleResAddList.add(roleResEntity);
                } else {//数据库中已有则判断是否需要更新
                    if (!oldRoleResEntity.getIncludeSub().equals(dto.getResIncludeSubList().contains(resId))) {
                        oldRoleResEntity.setIncludeSub(!oldRoleResEntity.getIncludeSub());
                        roleResUpdateList.add(oldRoleResEntity);
                    }
                }
            });
            //遍历当前系统中的角色与资源关联关系，如果该关联关系中的资源没有被用户选择，则加入到删除列表
            roleResList.forEach(roleRes -> {
                if (!dto.getResList().contains(roleRes.getResId())) {
                    roleResDelList.add(roleRes.getId());
                }
            });
            //批量新增角色与资源关联列表
            if (!roleResAddList.isEmpty()) {
                db.insertable(roleResAddList).batch().executeRows();
            }
            //批量更新角色与资源关联列表
            if (!roleResUpdateList.isEmpty()) {
                db.updatable(roleResUpdateList).batch().executeRows();
            }
            //批量删除角色与资源关联列表
            if (!roleResDelList.isEmpty()) {
                db.deletable(SysRoleResEntity.class)
                        .where(roleRes -> roleRes.id().in(roleResDelList))
                        .executeRows();
            }
            //region 业务权限关联处理
            if (dto.getBizPermList() == null) {//与菜单/资源语义一致：不传视为清空
                dto.setBizPermList(new ArrayList<>());
            }
            //业务权限采用删旧插新方式同步
            db.deletable(SysRoleBizPermEntity.class)
                    .where(roleBizPerm -> roleBizPerm.roleId().eq(dto.getId()))
                    .executeRows();
            if (!dto.getBizPermList().isEmpty()) {
                //批量写入新的角色与业务授权关系
                db.insertable(bizPermListToEntities(dto.getId(), dto.getBizPermList())).batch().executeRows();
            }
            //endregion
            afterTranCommit(() -> eventBusService.publishAsync(new RoleEvent(BusinessType.UPDATE, dto.getId())));
            //endregion
            //endregion
        }
    }

    /**
     * 将角色业务权限DTO列表转换为角色业务授权关联实体列表
     *
     * @param roleId      角色ID
     * @param bizPermList 角色业务权限DTO列表
     * @return 角色业务授权关联实体列表
     */
    private List<SysRoleBizPermEntity> bizPermListToEntities(Long roleId, List<RoleBizPermDTO> bizPermList) {
        var list = new ArrayList<SysRoleBizPermEntity>();
        bizPermList.forEach(item -> {
            var roleBizPerm = new SysRoleBizPermEntity();
            roleBizPerm.setId(IdUtils.getId());
            roleBizPerm.setRoleId(roleId);
            roleBizPerm.setBusinessId(item.getBusinessId());
            roleBizPerm.setPerms(String.join(",", item.getPerms()));
            list.add(roleBizPerm);
        });
        return list;
    }

    @Override
    public EasyPageResult<SysUserDTO> getUserPageList(@Validated RoleUserQuery query) {
        return db.queryable(SysUserEntity.class)
                .whereObject(query)
                .where(user -> user.roles().any(role -> role.id().eq(query.getRoleId())))
                .orderByObject(query.getSortParam() != null, query.getSortParam())
                .select(SysUserDTO.class)
                .toPageResult(query.getPageNum(), query.getPageSize());
    }

    @Override
    @Lock(value = LockKey.USER_ROLE_EDIT, name = userRoleBusinessName)
    public void deleteUsers(@NotNull(message = "roleId不能null") Long roleId, @NotNull(message = "userIds不能null") List<Long> userIds) {
        AssertUtils.notEmpty(userIds, "userIds不能为空！");
        var list = db.queryable(SysUserRoleEntity.class)
                .where(userRole -> {
                    userRole.roleId().eq(roleId);
                    userRole.userId().in(userIds);
                })
                .toList();
        if (!list.isEmpty()) {
            db.deletable(list).executeRows();
            eventBusService.publishAsync(new UserRoleEvent(BusinessType.DELETE, list));
        }
    }

    @Override
    @Lock(value = LockKey.USER_ROLE_EDIT, name = userRoleBusinessName)
    public void addUsers(@NotNull(message = "roleId不能null") Long roleId, @NotNull(message = "userIds不能null") List<Long> userIds) {
        AssertUtils.isTrue(query(role -> role.id().eq(roleId)).any(), "角色id[" + roleId + "]不存在！");
        if (userIds.stream().anyMatch(id -> id == null)) {
            throw new ArgumentException("userIds中有null项！");
        }
        if (userIds.stream().distinct().toList().size() != userIds.size()) {
            throw new ArgumentException("userIds中有重复项！");
        }
        var dbUserIds = db.queryable(SysUserEntity.class).whereByIds(userIds).selectColumn(user -> user.id()).toList();
        var diff = userIds.stream().filter(id -> !dbUserIds.contains(id)).toList();
        if (!diff.isEmpty()) {
            throw new ArgumentException("userIds中有不存在的项:[" + diff + "]");
        }
        var dbRoleUserIds = db.queryable(SysUserRoleEntity.class)
                .where(userRole -> {
                    userRole.roleId().eq(roleId);
                    userRole.userId().in(userIds);
                }).selectColumn(userRole -> userRole.userId()).toList();
        var list = new ArrayList<SysUserRoleEntity>();
        userIds.forEach(userId -> {
            if (!dbRoleUserIds.contains(userId)) {
                var userRole = new SysUserRoleEntity();
                userRole.setRoleId(roleId);
                userRole.setUserId(userId);
                list.add(userRole);
            }
        });
        if(!list.isEmpty()) {
            db.insertable(list).batch().executeRows();
            eventBusService.publishAsync(new UserRoleEvent(BusinessType.ADD, list));
        }
    }

    /**
     * 启动同步的表清单（判存建表；已存在则比对索引并补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysRoleEntity.class, SysRoleResEntity.class, SysRoleMenuEntity.class, SysRoleBizPermEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }
}
