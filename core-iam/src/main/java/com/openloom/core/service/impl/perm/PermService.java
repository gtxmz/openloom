package com.openloom.core.service.impl.perm;

import com.easy.query.core.api.pagination.DefaultPageResult;
import com.easy.query.core.api.pagination.EasyPageResult;
import com.easy.query.core.proxy.sql.Select;
import com.openloom.common.exception.ArgumentException;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.JsonUtils;
import com.openloom.common.utils.ListUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.utils.TreeUtils;
import com.openloom.core.constant.Perms;
import com.openloom.core.kernel.base.Entity;
import com.openloom.core.domain.bizModule.SysBusinessEntity;
import com.openloom.core.domain.dept.SysDeptEntity;
import com.openloom.core.domain.dept.SysDeptMenuEntity;
import com.openloom.core.domain.menu.*;
import com.openloom.core.domain.menu.proxy.SysMenuEntityProxy;
import com.openloom.core.domain.perm.*;
import com.openloom.core.domain.post.SysPostDeptEntity;
import com.openloom.core.domain.post.SysPostEntity;
import com.openloom.core.domain.post.SysPostMenuEntity;
import com.openloom.core.domain.post.SysPostRoleEntity;
import com.openloom.core.domain.role.SysRoleBizPermEntity;
import com.openloom.core.domain.role.SysRoleEntity;
import com.openloom.core.domain.role.SysRoleMenuEntity;
import com.openloom.core.domain.user.*;
import com.openloom.core.service.*;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.service.impl.perm.PermCacheSupport;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;
import com.openloom.core.service.bizModule.IBizModelService;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.perm.IPermService;
import com.openloom.core.service.user.IAdminService;

@Component
@Valid
@XSlf4j
public class PermService extends BaseService<SysMenuEntity, SysMenuEntityProxy> implements IPermService {
    @Inject
    protected IAdminService adminService;
    @Inject
    protected ICacheService cacheService;
    @Inject
    protected IBizModelService bizModelService;
    //菜单权限查询结果缓存的过期时间（秒），仅作为意外情况的兜底，正常情况下由失效机制保证新鲜度
    protected static final int PERM_CACHE_TTL = 30 * 60;

    /**
     * 根据当前账号权限查询所有菜单列表（包括权限按钮）
     */
    protected List<SysMenuDTO> getListByUser(Long userId, MenuPlatform platform) {
        if (userId == null) {
            return new ArrayList<>();
        }
        // 普通用户表
        var userEntity = db.queryable(SysUserEntity.class).whereById(userId).firstOrNull();
        List<SysMenuDTO> menuListFromAdmin;
        if (userEntity == null) {
            // 用户表未找到则去超级管理员用户表中查询
            var superUser = adminService.getById(userId);
            if (superUser == null) {// 仍未找到则报错
                throw new ArgumentException("用户ID[" + userId + "]不存在");
            }
            menuListFromAdmin = query().where(menu -> {
                menu.enable().eq(true);// 过滤掉已停用的菜单
                if (platform != null) {
                    menu.platform().eq(platform);
                }
            }).orderBy(menu -> menu.sort().asc()).toList(SysMenuDTO.class);
            menuListFromAdmin.forEach(item -> item.setAllSource(new ArrayList<>(List.of("超级管理员"))));
            return menuListFromAdmin;
        } else {
            if (userEntity.getCompAdmin()) {
                menuListFromAdmin = query().where(menu -> {
                            menu.isSystem().eq(false);
                            menu.enable().eq(true);// 过滤掉已停用的菜单
                            if (platform != null) {
                                menu.platform().eq(platform);
                            }
                        }).orderBy(menu -> menu.sort().asc())
                        .select(menu -> Select.of(SysMenuDTO.class, menu.FETCHER.allFields()
                                , menu.expression().constant("管理员")
                                        .as(SysMenuDTO.Fields.source))).toList();
                addMenuPermSource(menuListFromAdmin);
            } else {
                menuListFromAdmin = new ArrayList<>();
            }
        }
        // 用户-角色-菜单
        var menuListFromUserRole = query()
                .leftJoin(SysRoleMenuEntity.class, (menu, roleMenu) -> roleMenu.menuId().eq(menu.id()))
                .leftJoin(SysUserRoleEntity.class, (_, roleMenu, userRole) -> userRole.roleId().eq(roleMenu.roleId()))
                .leftJoin(SysRoleEntity.class, (_, roleMenu, _, role) -> role.id().eq(roleMenu.roleId()))
                .leftJoin(SysUserEntity.class, (_, _, userRole, _, user) -> user.id().eq(userRole.userId()))
                .where((menu, _, userRole, role, user) -> {
                    userRole.userId().eq(userId);
                    menu.enable().eq(true);
                    role.enable().eq(true);
                    user.enable().eq(true);
                    user.or(() -> {
                        user.overdueTime().isNull();
                        user.overdueTime().gt(LocalDateTime.now());
                    });
                    if (platform != null) {
                        menu.platform().eq(platform);
                    }
                }).select((menu, _, _, role, _) ->
                        Select.of(SysMenuDTO.class, menu.FETCHER.allFields(),
                                menu.expression().stringFormat("用户[{0},{1}] ⇒ 角色[{2}] ⇒ 菜单[{3}]", userEntity.getAccount(), userEntity.getName(),
                                        role.name(), menu.title()).as(SysMenuDTO.Fields.source))
                ).toList();
        addMenuPermSource(menuListFromUserRole);
        // 用户-岗位
        var userPostIdList = db.queryable(SysUserPostEntity.class)
                .leftJoin(SysUserEntity.class, (userPost, user) -> userPost.userId().eq(user.id()))
                .where((userPost, user) -> {
                    userPost.userId().eq(userId);
                    user.enable().eq(true);
                    user.or(() -> {
                        user.overdueTime().isNull();
                        user.overdueTime().gt(LocalDateTime.now());
                    });
                })
                .select((userPost, _) -> userPost.postId()).toList();
        // 用户-岗位-菜单
        var menuListFromUserPost = query()
                .leftJoin(SysPostMenuEntity.class, (menu, postMenu) -> menu.id().eq(postMenu.menuId()))
                .leftJoin(SysPostEntity.class, (_, postMenu, post) -> postMenu.postId().eq(post.id()))
                .where((menu, _, post) -> {
                    post.id().in(userPostIdList);
                    menu.enable().eq(true);// 过滤掉已停用的菜单
                    if (platform != null) {
                        menu.platform().eq(platform);
                    }
                }).select((menu, _, post) ->
                        Select.of(SysMenuDTO.class, menu.FETCHER.allFields(), menu.expression().stringFormat("用户[{0},{1}] ⇒ 岗位[{2}] ⇒ 菜单[{3}]",
                                userEntity.getAccount(), userEntity.getName(), post.name(), menu.title()).as(SysMenuDTO.Fields.source)))
                .toList();
        addMenuPermSource(menuListFromUserPost);
        // 用户-岗位-角色-菜单
        var menuListFromUserPostRole = query()
                .leftJoin(SysRoleMenuEntity.class, (menu, roleMenu) -> roleMenu.menuId().eq(menu.id()))
                .leftJoin(SysPostRoleEntity.class, (_, roleMenu, postRole) -> postRole.roleId().eq(roleMenu.roleId()))
                .leftJoin(SysRoleEntity.class, (_, roleMenu, _, role) -> role.id().eq(roleMenu.roleId()))
                .leftJoin(SysPostEntity.class, (_, _, postRole, _, post) -> post.id().eq(postRole.postId()))
                .where((menu, _, _, _, post) -> {
                    post.id().in(userPostIdList);
                    menu.enable().eq(true);// 过滤掉已停用的菜单
                    if (platform != null) {
                        menu.platform().eq(platform);
                    }
                }).select((menu, _, _, role, post) ->
                        Select.of(SysMenuDTO.class, menu.FETCHER.allFields(), menu.expression().stringFormat("用户[{0},{1}] ⇒ 岗位[{2}] ⇒ 角色[{3}] ⇒ 菜单[{4}]",
                                        userEntity.getAccount(), userEntity.getName(), post.name(), role.name(), menu.title()).
                                as(SysMenuDTO.Fields.source)))
                .toList();
        addMenuPermSource(menuListFromUserPostRole);
        // 用户-岗位-部门-菜单（直接关联的）
        var menuListFromUserPostDept = query()
                .leftJoin(SysDeptMenuEntity.class, (menu, deptMenu) -> menu.id().eq(deptMenu.menuId()))
                .leftJoin(SysPostDeptEntity.class, (_, deptMenu, postDept) -> postDept.deptId().eq(deptMenu.deptId()))
                .leftJoin(SysDeptEntity.class, (_, _, postDept, dept) -> postDept.deptId().eq(dept.id()))
                .leftJoin(SysPostEntity.class, (_, _, postDept, _, post) -> postDept.postId().eq(post.id()))
                .leftJoin(SysUserPostEntity.class, (_, _, _, _, post, userPost) -> userPost.postId().eq(post.id()))
                .leftJoin(SysUserEntity.class, (_, _, _, _, _, userPost, user) -> userPost.userId().eq(user.id()))
                .where((menu, _, _, _, _, userPost, user) -> {
                    user.id().eq(userId);
                    userPost.mainPost().eq(true);
                    menu.enable().eq(true);// 过滤掉已停用的菜单
                    user.enable().eq(true);
                    user.or(() -> {
                        user.overdueTime().isNull();
                        user.overdueTime().gt(LocalDateTime.now());
                    });
                    if (platform != null) {
                        menu.platform().eq(platform);
                    }
                }).select((menu, _, _, dept, post, _, _) ->
                        Select.of(SysMenuDTO.class, menu.FETCHER.allFields(), menu.expression().stringFormat("用户[{0},{1}] ⇒ 主岗位[{2}] ⇒ 部门[{3}] ⇒ 菜单[{4}]",
                                        userEntity.getAccount(), userEntity.getName(), post.name(), dept.name(), menu.title()).
                                as(SysMenuDTO.Fields.source)))
                .toList();
        addMenuPermSource(menuListFromUserPostDept);
        // 用户-岗位-部门-菜单（从上级部门继承来的）
        // 部门列表（从用户->岗位而来）
        List<SysMenuDTO> menuListFromUserPostDept2 = new ArrayList<>();
        var mainPostEntity = db.queryable(SysPostEntity.class)
                .leftJoin(SysUserPostEntity.class, (post, userPost) -> post.id().eq(userPost.postId()))
                .leftJoin(SysUserEntity.class, (_, userPost, user) -> userPost.userId().eq(user.id()))
                .where((_, userPost, user) -> {
                    userPost.userId().eq(userId);
                    userPost.mainPost().eq(true);
                    user.enable().eq(true);
                    user.or(() -> {
                        user.overdueTime().isNull();
                        user.overdueTime().gt(LocalDateTime.now());
                    });
                }).firstOrNull();
        if (mainPostEntity != null) {
            var deptEntity = db.queryable(SysDeptEntity.class)
                    .leftJoin(SysPostDeptEntity.class, (dept, postDept) -> dept.id().eq(postDept.deptId()))
                    .where((_, postDept) -> postDept.postId().eq(mainPostEntity.getId()))
                    .firstOrNull();
            if (deptEntity != null) {
                // 用户对应部门的所有上级部门
                var deptIdList = new ArrayList<>(StringUtils.isEmpty(deptEntity.getAncestors()) ? List.of() :
                        Arrays.stream(deptEntity.getAncestors().split(",")).map(i -> {
                            try {
                                return Long.parseLong(i);
                            } catch (NumberFormatException e) {
                                return null;
                            }
                        }).filter(Objects::nonNull).toList());
                // 上级部门具备的菜单权限并且允许下级部门继承的
                menuListFromUserPostDept2 = query()
                        .leftJoin(SysDeptMenuEntity.class, (menu, deptMenu) -> deptMenu.menuId().eq(menu.id()))
                        .leftJoin(SysDeptEntity.class, (_, deptMenu, dept) -> dept.id().eq(deptMenu.deptId()))
                        .where((menu, deptMenu, _) -> {
                            deptMenu.inherit().eq(true);// 允许下级部门继承菜单权限的
                            deptMenu.deptId().in(deptIdList.stream().distinct().toList());
                            menu.enable().eq(true);// 过滤掉已停用的菜单
                            if (platform != null) {
                                menu.platform().eq(platform);
                            }
                        }).select((menu, _, dept) ->
                                Select.of(SysMenuDTO.class, menu.FETCHER.allFields(),
                                        menu.expression().stringFormat("用户[{0},{1}] ⇒ 主岗位[{2}] ⇒ 部门[{3}] ⇒ 继承自 ⇒ 部门[{4}] ⇒ 菜单[{5}]",
                                                        userEntity.getAccount(), userEntity.getName(), mainPostEntity.getName(), deptEntity.getName(),
                                                        dept.name(), menu.title()).
                                                as(SysMenuDTO.Fields.source)))
                        .toList();
                addMenuPermSource(menuListFromUserPostDept2);
            }
        }
        // 查询当前用户直接关联的菜单权限（待添加的）
        var menuListFromUserToAdd = query()
                .leftJoin(SysUserMenuEntity.class, (menu, userMenu) -> menu.id().eq(userMenu.menuId()))
                .leftJoin(SysUserEntity.class, (_, userMenu, user) -> userMenu.userId().eq(user.id()))
                .where((menu, userMenu, user) -> {
                    userMenu.userId().eq(userId);
                    userMenu.type().eq(UserMenuType.AUTHORIZE);
                    menu.enable().eq(true);//过滤掉已停用的菜单
                    user.enable().eq(true);
                    user.or(() -> {
                        user.overdueTime().isNull();
                        user.overdueTime().gt(LocalDateTime.now());
                    });
                    if (platform != null) {
                        menu.platform().eq(platform);
                    }
                })
                .select((menu, _, _) -> Select.of(SysMenuDTO.class, menu.FETCHER.allFields(),
                        menu.expression().stringFormat("用户[{0},{1}] ⇒ 菜单[{2}]", userEntity.getAccount(), userEntity.getName(), menu.title()).
                                as(SysMenuDTO.Fields.source)))
                .toList();
        addMenuPermSource(menuListFromUserToAdd);
        // 查询当前用户直接关联的菜单权限（待删除的）
        var menuListFromUserToDel = query()
                .leftJoin(SysUserMenuEntity.class, (menu, userMenu) -> menu.id().eq(userMenu.menuId()))
                .leftJoin(SysUserEntity.class, (_, userMenu, user) -> userMenu.userId().eq(user.id()))
                .where((menu, userMenu, user) -> {
                    userMenu.userId().eq(userId);
                    userMenu.type().eq(UserMenuType.PROHIBIT);
                    user.enable().eq(true);
                    user.or(() -> {
                        user.overdueTime().isNull();
                        user.overdueTime().gt(LocalDateTime.now());
                    });
                    if (platform != null) {
                        menu.platform().eq(platform);
                    }
                })
                .selectColumn((menu, _, _) -> menu.id())
                .toList();
        // 通用角色对应的菜单
        var menuListFromGlobalRole = query()
                .leftJoin(SysRoleMenuEntity.class, (menu, roleMenu) -> roleMenu.menuId().eq(menu.id()))
                .leftJoin(SysRoleEntity.class, (_, roleMenu, role) -> roleMenu.roleId().eq(role.id()))
                .where((menu, _, role) -> {
                    role.global().eq(true);
                    role.enable().eq(true);
                    menu.enable().eq(true);
                    if (platform != null) {
                        menu.platform().eq(platform);
                    }
                })
                .select((menu, _, role) -> Select.of(SysMenuDTO.class, menu.FETCHER.allFields(),
                        menu.expression().stringFormat("用户[{0},{1}] ⇒ 通用角色[{2}]",
                                        userEntity.getAccount(), userEntity.getName(), role.name()).
                                as(SysMenuDTO.Fields.source)))
                .toList();
        addMenuPermSource(menuListFromGlobalRole);
        // 全局的菜单列表
        var menuListFromGlobal = query(menu -> {
            menu.global().eq(true);
            menu.isSystem().eq(false);
            menu.enable().eq(true);
            if (platform != null) {
                menu.platform().eq(platform);
            }
        }).select((menu) -> Select.of(SysMenuDTO.class, menu.FETCHER.allFields(),
                menu.expression().constant("全局菜单").as(SysMenuDTO.Fields.source))).toList();
        addMenuPermSource(menuListFromGlobal);
        List<SysMenuDTO> result = new ArrayList<>();
        mergeMenuList(menuListFromAdmin, result, menuListFromUserToDel);
        // 用户-角色-菜单
        mergeMenuList(menuListFromUserRole, result, menuListFromUserToDel);
        // 用户-岗位-菜单
        mergeMenuList(menuListFromUserPost, result, menuListFromUserToDel);
        // 用户-岗位-角色-菜单
        mergeMenuList(menuListFromUserPostRole, result, menuListFromUserToDel);
        // 用户-岗位-部门-菜单（直接关联的）
        mergeMenuList(menuListFromUserPostDept, result, menuListFromUserToDel);
        // 用户-岗位-部门-菜单（从上级部门继承来的）
        mergeMenuList(menuListFromUserPostDept2, result, menuListFromUserToDel);
        // 全局菜单
        mergeMenuList(menuListFromGlobal, result, menuListFromUserToDel);
        // 通用角色对应的菜单
        mergeMenuList(menuListFromGlobalRole, result, menuListFromUserToDel);
        // 用户-菜单
        mergeMenuList(menuListFromUserToAdd, result, menuListFromUserToDel);
        // 移除没有子菜单的并且类型为文件夹的菜单
        for (int i = result.size() - 1; i >= 0; i--) {
            var item = result.get(i);
            if (item.getType().equals(MenuType.DIR) && result.stream()
                    .noneMatch(menu -> menu.getAncestors() != null && menu.getAncestors().contains("," + item.getId() + ","))) {
                result.remove(i);
            }
        }
        return result.stream().sorted(Comparator.comparingInt(menu -> menu.getSort())).toList();
    }

    @Override
    public List<SysMenuRouterDTO> getMenuPermsByUser(@NotNull(message = "用户id不能为空") Long userId) {
        return getMenuPermsByUser(userId, null);
    }

    @Override
    public List<SysMenuRouterDTO> getMenuPermsByUser(@NotNull(message = "用户id不能为空") Long userId, MenuPlatform platform) {
        //先读缓存，命中则直接返回（每次读取都会反序列化出新的对象，后续树形构建等修改不会污染缓存）
        var cacheKey = PermCacheSupport.getMenuPermKey(userId, platform);
        try {
            List<SysMenuRouterDTO> cached = cacheService.get(cacheKey, JsonUtils.listType(SysMenuRouterDTO.class).getType());
            if (cached != null) {
                return cached;
            }
        } catch (Exception e) {
            //读缓存出错不阻断业务，降级为直接查库（写入缓存的异常已在store时处理）
            log.error("==> 读取用户菜单权限缓存出错，降级为查库", e);
        }
        var result = computeMenuPermsByUser(userId, platform);
        try {
            cacheService.store(cacheKey, result, PERM_CACHE_TTL);
        } catch (Exception e) {
            log.error("==> 写入用户菜单权限缓存出错", e);
        }
        return result;
    }

    /**
     * 查询指定用户具备权限的所有菜单列表（包括权限按钮），实际执行查询的逻辑（不走缓存）
     */
    protected List<SysMenuRouterDTO> computeMenuPermsByUser(Long userId, MenuPlatform platform) {
        // 查询所有菜单
        var allMenuList = query(menu -> {
            menu.enable().eq(true);// 过滤掉已停用的
            if (platform != null) {
                menu.platform().eq(platform);
            }
        }).orderBy(menu -> menu.sort().asc()).toList();
        var entityList = getListByUser(userId, platform);
        List<SysMenuRouterDTO> menuVoList = new ArrayList<>();
        // 需要在查询结果中增加的菜单id列表，主要是查询出的菜单可能不是一级菜单，为了保持前端显示正确的树形结构，需要把它的所有上级菜单都加上
        var addList = new ArrayList<Long>();
        // 遍历判断需要增加的菜单Id
        entityList.forEach(item -> {
            addList.addAll(TreeUtils.getParentIds(allMenuList, item));
            menuVoList.add(item.toMenuRouterDTO());
        });
        addList.forEach(item -> {
            var menuVo = menuVoList.stream().filter(i -> i.getId().equals(item)).findFirst().orElse(null);
            if (menuVo == null) {
                var entity = allMenuList.stream().filter(i -> i.getId().equals(item)).findFirst().orElse(null);
                if (entity != null) {
                    if (entity.getAllSource() == null) {
                        entity.setAllSource(new ArrayList<>());
                    }
                    entity.getAllSource().add("子菜单");
                    menuVoList.add(entity.toMenuRouterDTO());
                }
            } else {
                if (menuVo.getAllSource() == null) {
                    menuVo.setAllSource(new ArrayList<>());
                }
                if (!menuVo.getAllSource().contains("子菜单")) {
                    menuVo.getAllSource().add("子菜单");
                }
            }
        });
        menuVoList.sort(Comparator.comparingInt(SysMenuRouterDTO::getSort));
        return menuVoList;
    }

    /**
     * 查询具备某个菜单权限的用户（包括被禁用该菜单权限的用户）
     * 每次都是全量查询然后对最终结果分页
     *
     * @param query 筛选的参数
     * @return 分页查询结果
     */
    @Override
    public EasyPageResult<PermUser> getUsersByMenu(@NotNull(message = "请求参数不能为空") PermUserQuery query) {
        var menuId = query.getMenuId();
        if (menuId == null || menuId.equals(0L)) {
            return new DefaultPageResult<>(0, List.of());
        }
        var menuEntity = db.queryable(SysMenuEntity.class).whereById(menuId).firstOrNull();
        AssertUtils.notNull(menuEntity, "菜单ID[" + menuId + "]不存在");
        // 当前查询的菜单的所有子菜单（祖籍串首尾带逗号，like(",id,")精确分段匹配）
        var subMenuIds = db.queryable(SysMenuEntity.class).where(menu ->
                        menu.ancestors().like("," + menuId + ",")).toList()
                .stream().map(Entity::getId).toList();
        // 当前查询的菜单的所有父菜单
        List<Long> parentMenuIds = menuEntity.getAncestors() == null ? List.of() :
                Arrays.stream(menuEntity.getAncestors().split(",")).filter(StringUtils::isNotEmpty).map(Long::parseLong).toList();
        // 被禁用该菜单权限的用户
        var disabledUsers = db.queryable(SysUserEntity.class)
                .leftJoin(SysUserMenuEntity.class, (user, userMenu) -> user.id().eq(userMenu.userId()))
                .leftJoin(SysMenuEntity.class, (_, userMenu, menu) -> userMenu.menuId().eq(menu.id()))
                .where((user, userMenu, menu) -> {
                    userMenu.type().eq(UserMenuType.PROHIBIT);
                    menu.or(() -> {
                        menu.id().eq(menuId);
                        menu.id().in(parentMenuIds);
                    });
                    if (StringUtils.isNotEmpty(query.getAccount())) {
                        user.account().like(query.getAccount());
                    }
                    if (StringUtils.isNotEmpty(query.getName())) {
                        user.name().like(query.getName());
                    }
                }).select((user, userMenu, menu) -> Select.of(PermUser.class, user.id(), menu.ancestors(), userMenu.menuId(),
                        user.account(), user.name(), user.expression().constant("禁用").as(PermUser.Fields.sourceName),
                        user.expression().constant(false).as(PermUser.Fields.enable)))
                .toList();
        var userToDel = disabledUsers.stream().map(PermUser::getId).toList();
        // 菜单->用户
        var menuUserList = query()
                .leftJoin(SysUserMenuEntity.class, (menu, userMenu) -> menu.id().eq(userMenu.menuId()))
                .leftJoin(SysUserEntity.class, (_, userMenu, user) -> userMenu.userId().eq(user.id()))
                .where((menu, userMenu, user) -> {
                    menu.or(() -> {
                        menu.id().eq(menuId);
                        if (ListUtils.isNotEmpty(subMenuIds)) {
                            menu.id().in(subMenuIds);
                        }
                    });
                    userMenu.type().eq(UserMenuType.AUTHORIZE);
                    user.id().isNotNull();
                    if (StringUtils.isNotEmpty(query.getAccount())) {
                        user.account().like(query.getAccount());
                    }
                    if (StringUtils.isNotEmpty(query.getName())) {
                        user.name().like(query.getName());
                    }
                })
                .select((menu, userMenu, user) -> Select.of(PermUser.class, user.FETCHER.allFields(), menu.ancestors(),
                        user.expression().stringFormat("菜单[{0}] ⇒ 用户[{1},{2}]", menu.title(), user.account(), user.name())
                                .as(PermUser.Fields.sourceName), userMenu.menuId(),
                        user.expression().constant(true).as(PermUser.Fields.enable)))
                .toList();
        menuUserList.forEach(entity -> {
            if (!entity.getMenuId().equals(menuId)) {
                entity.setSourceName("子" + entity.getSourceName());
            }
        });
        // 菜单->角色->用户
        var menuRoleUser = query()
                .leftJoin(SysRoleMenuEntity.class, (menu, roleMenu) -> menu.id().eq(roleMenu.menuId()))
                .leftJoin(SysUserRoleEntity.class, (_, roleMenu, userRole) -> roleMenu.roleId().eq(userRole.roleId()))
                .leftJoin(SysRoleEntity.class, (_, _, userRole, role) -> userRole.roleId().eq(role.id()))
                .leftJoin(SysUserEntity.class, (_, _, userRole, _, user) -> userRole.userId().eq(user.id()))
                .where((menu, _, _, role, user) -> {
                    menu.or(() -> {
                        menu.id().eq(menuId);
                        if (ListUtils.isNotEmpty(subMenuIds)) {
                            menu.id().in(subMenuIds);
                        }
                    });
                    user.id().isNotNull();
                    if (StringUtils.isNotEmpty(query.getAccount())) {
                        user.account().like(query.getAccount());
                    }
                    if (StringUtils.isNotEmpty(query.getName())) {
                        user.name().like(query.getName());
                    }
                    role.enable().eq(true);
                    user.enable().eq(true);
                    user.or(() -> {
                        user.overdueTime().isNull();
                        user.overdueTime().gt(LocalDateTime.now());
                    });
                })
                .select((menu, roleMenu, _, role, user) -> Select.of(PermUser.class, user.FETCHER.allFields(), menu.ancestors(),
                        user.expression().stringFormat("菜单[{0}] ⇒ 角色[{1}] ⇒ 用户[{2},{3}]", menu.title(), role.name(), user.account(), user.name())
                                .as(PermUser.Fields.sourceName), roleMenu.menuId(),
                        user.expression().constant(true).as(PermUser.Fields.enable)))
                .toList();
        menuRoleUser.forEach(entity -> {
            if (!entity.getMenuId().equals(menuId)) {
                entity.setSourceName("子" + entity.getSourceName());
            }
        });
        // 菜单->角色->岗位->用户
        var menuRolePostUser = query()
                .leftJoin(SysRoleMenuEntity.class, (menu, roleMenu) -> menu.id().eq(roleMenu.menuId()))
                .leftJoin(SysRoleEntity.class, (_, roleMenu, role) -> roleMenu.roleId().eq(role.id()))
                .leftJoin(SysPostRoleEntity.class, (_, _, role, postRole) -> postRole.roleId().eq(role.id()))
                .leftJoin(SysPostEntity.class, (_, _, _, postRole, post) -> post.id().eq(postRole.postId()))
                .leftJoin(SysUserPostEntity.class, (_, _, _, _, post, userPost) -> userPost.postId().eq(post.id()))
                .leftJoin(SysUserEntity.class, (_, _, _, _, _, userPost, user) -> userPost.userId().eq(user.id()))
                .where((menu, _, _, _, _, _, user) -> {
                    menu.or(() -> {
                        menu.id().eq(menuId);
                        if (ListUtils.isNotEmpty(subMenuIds)) {
                            menu.id().in(subMenuIds);
                        }
                    });
                    user.id().isNotNull();
                    if (StringUtils.isNotEmpty(query.getAccount())) {
                        user.account().like(query.getAccount());
                    }
                    if (StringUtils.isNotEmpty(query.getName())) {
                        user.name().like(query.getName());
                    }
                })
                .select((menu, roleMenu, role, _, post, _, user) -> Select.of(PermUser.class, user.FETCHER.allFields(),
                        menu.ancestors(), user.expression().stringFormat("菜单[{0}] ⇒ 角色[{1}] ⇒ 岗位[{2}] ⇒ 用户[{3},{4}]",
                                        menu.title(), role.name(), post.name(), user.account(), user.name()).
                                as(PermUser.Fields.sourceName), roleMenu.menuId(),
                        user.expression().constant(true).as(PermUser.Fields.enable)))
                .toList();
        menuRolePostUser.forEach(entity -> {
            if (!entity.getMenuId().equals(menuId)) {
                entity.setSourceName("子" + entity.getSourceName());
            }
        });
        // 菜单->岗位->用户
        var menuPostUser = query()
                .leftJoin(SysPostMenuEntity.class, (menu, postMenu) -> menu.id().eq(postMenu.menuId()))
                .leftJoin(SysPostEntity.class, (_, postMenu, post) -> postMenu.postId().eq(post.id()))
                .leftJoin(SysUserPostEntity.class, (_, _, post, userPost) -> userPost.postId().eq(post.id()))
                .leftJoin(SysUserEntity.class, (_, _, _, userPost, user) -> userPost.userId().eq(user.id()))
                .where((menu, _, _, _, user) -> {
                    menu.or(() -> {
                        menu.id().eq(menuId);
                        if (ListUtils.isNotEmpty(subMenuIds)) {
                            menu.id().in(subMenuIds);
                        }
                    });
                    user.id().isNotNull();
                    if (StringUtils.isNotEmpty(query.getAccount())) {
                        user.account().like(query.getAccount());
                    }
                    if (StringUtils.isNotEmpty(query.getName())) {
                        user.name().like(query.getName());
                    }
                })
                .select((menu, postMenu, post, _, user) -> Select.of(PermUser.class, user.FETCHER.allFields(), menu.ancestors(),
                        user.expression().stringFormat("菜单[{0}] ⇒ 岗位[{1}] ⇒ 用户[{2},{3}]",
                                menu.title(), post.name(), user.account(), user.name()).as(PermUser.Fields.sourceName),
                        postMenu.menuId(), user.expression().constant(true).as(PermUser.Fields.enable)))
                .toList();
        menuPostUser.forEach(entity -> {
            if (!entity.getMenuId().equals(menuId)) {
                entity.setSourceName("子" + entity.getSourceName());
            }
        });
        // 菜单->部门->岗位->用户
        // 从上级部门继承来的
        var menuDeptPostUserFromSuperior = query()
                .leftJoin(SysDeptMenuEntity.class, (menu, deptMenu) -> menu.id().eq(deptMenu.menuId()))
                .leftJoin(SysDeptEntity.class, (_, deptMenu, parentDept) -> parentDept.id().eq(deptMenu.deptId()))
                .leftJoin(SysDeptEntity.class, (_, deptMenu, _, dept) -> {
                    deptMenu.inherit().eq(true);// 允许下级部门继承
                    // 通过祖籍列表精确分段匹配下级部门（祖籍串首尾带逗号，动态拼接",id,"后contains精确匹配）
                    // ancestors 列需一并转为字符串表达式：列取库内排序规则（如 utf8mb4_general_ci），而 CAST 结果取连接排序规则（如 utf8mb4_0900_ai_ci），
                    // 两者直接 LIKE 会报 Illegal mix of collations，故两侧统一为同一来源的字符串表达式
                    dept.ancestors().asAny().toStr().contains(dept.expression().constant(",").concat(deptMenu.deptId().toStr()).concat(","));
                })
                .leftJoin(SysPostDeptEntity.class, (_, _, _, dept, postDept) -> postDept.deptId().eq(dept.id()))
                .leftJoin(SysPostEntity.class, (_, _, _, _, postDept, post) -> postDept.postId().eq(post.id()))
                .leftJoin(SysUserPostEntity.class, (_, _, _, _, _, post, userPost) -> userPost.postId().eq(post.id()))
                .leftJoin(SysUserEntity.class, (_, _, _, _, _, _, userPost, user) -> userPost.userId().eq(user.id()))
                .where((menu, _, _, _, _, _, userPost, user) -> {
                    menu.or(() -> {
                        menu.id().eq(menuId);
                        if (ListUtils.isNotEmpty(subMenuIds)) {
                            menu.id().in(subMenuIds);
                        }
                    });
                    user.id().isNotNull();
                    if (StringUtils.isNotEmpty(query.getAccount())) {
                        user.account().like(query.getAccount());
                    }
                    if (StringUtils.isNotEmpty(query.getName())) {
                        user.name().like(query.getName());
                    }
                    userPost.mainPost().eq(true);// 主岗位
                })
                .select((menu, deptMenu, parentDept, dept, _, post, _, user) -> Select.of(PermUser.class, user.FETCHER.allFields(),
                        menu.ancestors(), user.expression().stringFormat("菜单[{0}] ⇒ 部门[{1}] ⇒ 被继承 ⇒ 部门[{2}] ⇒ 主岗位[{3}] ⇒ 用户[{4},{5}]",
                                        menu.title(), parentDept.name(), dept.name(), post.name(), user.account(), user.name()).
                                as(PermUser.Fields.sourceName), deptMenu.menuId(),
                        user.expression().constant(true).as(PermUser.Fields.enable)))
                .toList();
        menuDeptPostUserFromSuperior.forEach(entity -> {
            if (!entity.getMenuId().equals(menuId)) {
                entity.setSourceName("子" + entity.getSourceName());
            }
        });
        // 直接部门关联的
        var menuDeptPostUser = query()
                .leftJoin(SysDeptMenuEntity.class, (menu, deptMenu) -> menu.id().eq(deptMenu.menuId()))
                .leftJoin(SysDeptEntity.class, (_, deptMenu, dept) -> dept.id().eq(deptMenu.deptId()))
                .leftJoin(SysPostDeptEntity.class, (_, _, dept, postDept) -> postDept.deptId().eq(dept.id()))
                .leftJoin(SysPostEntity.class, (_, _, _, postDept, post) -> postDept.postId().eq(post.id()))
                .leftJoin(SysUserPostEntity.class, (_, _, _, _, post, userPost) -> userPost.postId().eq(post.id()))
                .leftJoin(SysUserEntity.class, (_, _, _, _, _, userPost, user) -> userPost.userId().eq(user.id()))
                .where((menu, _, _, _, _, userPost, user) -> {
                    menu.or(() -> {
                        menu.id().eq(menuId);
                        if (ListUtils.isNotEmpty(subMenuIds)) {
                            menu.id().in(subMenuIds);
                        }
                    });
                    user.id().isNotNull();
                    if (StringUtils.isNotEmpty(query.getAccount())) {
                        user.account().like(query.getAccount());
                    }
                    if (StringUtils.isNotEmpty(query.getName())) {
                        user.name().like(query.getName());
                    }
                    userPost.mainPost().eq(true);// 主岗位
                })
                .select((menu, deptMenu, dept, _, post, _, user) -> Select.of(PermUser.class, user.FETCHER.allFields(),
                        menu.ancestors(), user.expression().stringFormat("菜单[{0}] ⇒ 部门[{1}] ⇒ 主岗位[{2}] ⇒ 用户[{3},{4}]",
                                menu.title(), dept.name(), post.name(), user.account(), user.name()).as(PermUser.Fields.sourceName),
                        deptMenu.menuId(), user.expression().constant(true).as(PermUser.Fields.enable)))
                .toList();
        menuDeptPostUser.forEach(entity -> {
            if (!entity.getMenuId().equals(menuId)) {
                entity.setSourceName("子" + entity.getSourceName());
            }
        });
        List<PermUser> result = new ArrayList<>();
        mergeUserList(menuUserList, result, userToDel);
        mergeUserList(menuRoleUser, result, userToDel);
        mergeUserList(menuRolePostUser, result, userToDel);
        mergeUserList(menuPostUser, result, userToDel);
        mergeUserList(menuDeptPostUserFromSuperior, result, userToDel);
        mergeUserList(menuDeptPostUser, result, userToDel);
        if (!menuEntity.getIsSystem()) {// 不是系统菜单则加上所有管理员
            // 管理员用户
            var adminUser = db.queryable(SysUserEntity.class).where(user -> user.compAdmin().eq(true))
                    .select(user -> Select.of(PermUser.class, user.FETCHER.allFields(), user.expression().constant("管理员")
                                    .as(PermUser.Fields.sourceName),
                            user.expression().constant(menuEntity.getAncestors()).as(PermUser.Fields.ancestors),
                            user.expression().constant(menuId).as(PermUser.Fields.menuId),
                            user.expression().constant(true).as(PermUser.Fields.enable))).toList();
            mergeUserList(adminUser, result, userToDel);
        }
        if (menuEntity.getGlobal()) {// 全局菜单
            var allUsers = db.queryable(SysUserEntity.class).where(user -> {
                if (StringUtils.isNotEmpty(query.getAccount())) {
                    user.account().like(query.getAccount());
                }
                if (StringUtils.isNotEmpty(query.getName())) {
                    user.name().like(query.getName());
                }
            }).select(user -> Select.of(PermUser.class, user.id(),
                    user.account(), user.name(), user.expression().constant("全局菜单")
                            .as(PermUser.Fields.sourceName),
                    user.expression().constant(menuEntity.getAncestors()).as(PermUser.Fields.ancestors),
                    user.expression().constant(menuId).as(PermUser.Fields.menuId),
                    user.expression().constant(true).as(PermUser.Fields.enable))).toList();
            mergeUserList(allUsers, result, userToDel);
        }
        result.addAll(disabledUsers);
        if (query.getEnable() != null) {
            result = result.stream().filter(user -> user.getEnable().equals(query.getEnable())).toList();
        }
        int startIndex = (query.getPageNum() - 1) * query.getPageSize();
        if (startIndex > result.size()) {
            throw new ArgumentException("分页参数错误，超出当前数据量");
        }
        int endIndex = startIndex + query.getPageSize();
        if (endIndex > result.size()) {
            endIndex = result.size();
        }
        return new DefaultPageResult<>(result.size(), result.subList(startIndex, endIndex));
    }

    /**
     * 用户-角色来源关系（业务权限归并用；via=null 表示人员直连，否则为链路中段描述如 岗位[x]/全局角色）
     */
    private record RoleSource(Long userId, Long roleId, String via) {
    }

    @Override
    public EasyPageResult<BizPermRow> getBizPermByUser(@NotNull(message = "请求参数不能为空") BizPermQuery query) {
        var users = activeBizPermUsers(query.getAccount(), query.getName(), query.getUserId());
        if (users.isEmpty()) {
            return new DefaultPageResult<>(0, List.of());
        }
        var sources = userRoleSourcesByUsers(users.stream().map(Entity::getId).toList());
        return pagedBizPermRows(assembleBizPermRows(sources, users, null, null), query);
    }

    @Override
    public EasyPageResult<BizPermUserRow> getUsersByBizPerm(@NotNull(message = "请求参数不能为空") BizPermQuery query) {
        var rows = listBizPermDetails(query);
        if (rows.isEmpty()) {
            return new DefaultPageResult<>(0, List.of());
        }
        // 按用户聚合去重：一人一行，来源链路去重合并（与菜单→用户 mergeUserList 口径一致），明细行已按用户排序，LinkedHashMap 保持顺序
        var merged = new LinkedHashMap<Long, BizPermUserRow>();
        var bizNamesByUser = new HashMap<Long, LinkedHashSet<String>>();
        var permLabelsByUser = new HashMap<Long, LinkedHashSet<String>>();
        for (var row : rows) {
            var mergedRow = merged.computeIfAbsent(row.getUserId(), _ -> {
                var r = new BizPermUserRow();
                r.setUserId(row.getUserId());
                r.setAccount(row.getAccount());
                r.setName(row.getName());
                r.setBusinessId(row.getBusinessId());
                r.setBusinessName(row.getBusinessName());
                r.setAllSource(new ArrayList<>());
                return r;
            });
            bizNamesByUser.computeIfAbsent(row.getUserId(), _ -> new LinkedHashSet<>()).add(row.getBusinessName());
            if (StringUtils.isNotEmpty(row.getPermLabels())) {
                var labels = permLabelsByUser.computeIfAbsent(row.getUserId(), _ -> new LinkedHashSet<>());
                labels.addAll(Arrays.asList(row.getPermLabels().split("\\|")));
            }
            if (!mergedRow.getAllSource().contains(row.getSourceName())) {
                mergedRow.getAllSource().add(row.getSourceName());
            }
        }
        var result = new ArrayList<>(merged.values());
        // 业务名与命中权限按用户聚合去重后拼接（明细行已按 userId,businessId 排序，拼接序即业务序）
        result.forEach(r -> {
            r.setBusinessName(String.join("，", bizNamesByUser.get(r.getUserId())));
            var labels = permLabelsByUser.get(r.getUserId());
            r.setPermLabels(labels == null ? "" : String.join("、", labels));
        });
        int startIndex = (query.getPageNum() - 1) * query.getPageSize();
        if (startIndex > result.size()) {
            throw new ArgumentException("分页参数错误，超出当前数据量");
        }
        int endIndex = Math.min(startIndex + query.getPageSize(), result.size());
        return new DefaultPageResult<>(result.size(), result.subList(startIndex, endIndex));
    }

    @Override
    public List<BizPermRow> listBizPermDetails(@NotNull(message = "请求参数不能为空") BizPermQuery query) {
        var permType = query.getPermType();
        if (StringUtils.isNotEmpty(permType) && !Perms.isValidBizPermType(permType)) {
            throw new ArgumentException("非法权限点类型[" + permType + "]");
        }
        var businesses = resolveBizPermBusinesses(query);
        if (businesses.isEmpty()) {
            return List.of();
        }
        var roleIds = db.queryable(SysRoleBizPermEntity.class)
                .where(bp -> bp.businessId().in(businesses.stream().map(Entity::getId).toList()))
                .selectColumn(bp -> bp.roleId()).distinct().toList();
        if (roleIds.isEmpty()) {
            return List.of();
        }
        var sources = userRoleSourcesByRoles(roleIds);
        var userIdSet = sources.stream().map(RoleSource::userId).collect(Collectors.toSet());
        var users = activeBizPermUsers(query.getAccount(), query.getName(), null).stream()
                .filter(u -> userIdSet.contains(u.getId())).toList();
        // 逐业务组装（assembleBizPermRows 内部按 fixedBusiness 过滤授权行，共用 sources 不串业务），结果统一重排
        var rows = new ArrayList<BizPermRow>();
        for (var business : businesses) {
            rows.addAll(assembleBizPermRows(sources, users, business, permType));
        }
        rows.sort(Comparator.comparing(BizPermRow::getUserId).thenComparing(BizPermRow::getBusinessId));
        return rows;
    }

    /**
     * 解析业务→人员方向的目标业务集合：businessId 指定单业务；moduleId 指定模块及其全部子孙模块下的业务；都空=全部业务
     *
     * @param query 查询参数
     * @return 业务列表（模块/全部口径按 sort 升序）
     */
    private List<SysBusinessEntity> resolveBizPermBusinesses(BizPermQuery query) {
        if (query.getBusinessId() != null) {
            var business = db.queryable(SysBusinessEntity.class).whereById(query.getBusinessId()).firstOrNull();
            AssertUtils.notNull(business, "业务ID[" + query.getBusinessId() + "]不存在");
            return List.of(business);
        }
        if (query.getModuleId() != null) {
            AssertUtils.isTrue(bizModelService.getModelById(query.getModuleId()) != null,
                    "模块ID[" + query.getModuleId() + "]不存在");
            return db.queryable(SysBusinessEntity.class).where(b -> b.moduleId().eq(query.getModuleId()))
                    .orderBy(b -> b.sort().asc()).toList();
        }
        return db.queryable(SysBusinessEntity.class).orderBy(b -> b.sort().asc()).toList();
    }

    /**
     * 解析用户-角色来源关系：人员直连/岗位关联/全局角色三分支，与 getBizDataPerms 的角色解析口径一致
     *
     * @param userIds 用户ID集合
     * @return 来源关系列表
     */
    private List<RoleSource> userRoleSourcesByUsers(List<Long> userIds) {
        var result = new ArrayList<RoleSource>();
        //人员直连角色
        db.queryable(SysUserRoleEntity.class).where(ur -> ur.userId().in(userIds)).toList()
                .forEach(ur -> result.add(new RoleSource(ur.getUserId(), ur.getRoleId(), null)));
        //岗位关联角色
        var userPosts = db.queryable(SysUserPostEntity.class).where(up -> up.userId().in(userIds)).toList();
        if (!userPosts.isEmpty()) {
            var postIds = userPosts.stream().map(SysUserPostEntity::getPostId).distinct().toList();
            var postNames = db.queryable(SysPostEntity.class).where(p -> p.id().in(postIds)).toList().stream()
                    .collect(Collectors.toMap(Entity::getId, SysPostEntity::getName));
            db.queryable(SysPostRoleEntity.class).where(pr -> pr.postId().in(postIds)).toList()
                    .forEach(pr -> userPosts.stream().filter(up -> up.getPostId().equals(pr.getPostId()))
                            .forEach(up -> result.add(new RoleSource(up.getUserId(), pr.getRoleId(),
                                    "岗位[" + postNames.getOrDefault(pr.getPostId(), String.valueOf(pr.getPostId())) + "]"))));
        }
        //全局角色：所有启用用户均拥有
        db.queryable(SysRoleEntity.class).where(r -> {
            r.global().eq(true);
            r.enable().eq(true);
        }).toList().forEach(role ->
                userIds.forEach(userId -> result.add(new RoleSource(userId, role.getId(), "全局角色"))));
        return result;
    }

    /**
     * 反向解析用户-角色来源关系（按角色集合找用户），分支与 {@link #userRoleSourcesByUsers(List)} 一致
     *
     * @param roleIds 角色ID集合
     * @return 来源关系列表
     */
    private List<RoleSource> userRoleSourcesByRoles(List<Long> roleIds) {
        var result = new ArrayList<RoleSource>();
        //人员直连角色
        db.queryable(SysUserRoleEntity.class).where(ur -> ur.roleId().in(roleIds)).toList()
                .forEach(ur -> result.add(new RoleSource(ur.getUserId(), ur.getRoleId(), null)));
        //岗位关联角色
        var postRoles = db.queryable(SysPostRoleEntity.class).where(pr -> pr.roleId().in(roleIds)).toList();
        if (!postRoles.isEmpty()) {
            var postIds = postRoles.stream().map(SysPostRoleEntity::getPostId).distinct().toList();
            var postNames = db.queryable(SysPostEntity.class).where(p -> p.id().in(postIds)).toList().stream()
                    .collect(Collectors.toMap(Entity::getId, SysPostEntity::getName));
            db.queryable(SysUserPostEntity.class).where(up -> up.postId().in(postIds)).toList()
                    .forEach(up -> postRoles.stream().filter(pr -> pr.getPostId().equals(up.getPostId()))
                            .forEach(pr -> result.add(new RoleSource(up.getUserId(), pr.getRoleId(),
                                    "岗位[" + postNames.getOrDefault(up.getPostId(), String.valueOf(up.getPostId())) + "]"))));
        }
        //全局角色：所有启用用户均拥有
        var globalRoleIds = db.queryable(SysRoleEntity.class).where(r -> {
            r.id().in(roleIds);
            r.global().eq(true);
            r.enable().eq(true);
        }).selectColumn(r -> r.id()).toList();
        if (!globalRoleIds.isEmpty()) {
            activeBizPermUsers(null, null, null).forEach(user ->
                    globalRoleIds.forEach(roleId -> result.add(new RoleSource(user.getId(), roleId, "全局角色"))));
        }
        return result;
    }

    /**
     * 按来源关系与角色业务授权组装查询行（用户×角色×业务展开；停用角色与空权限记录不产生行，与 getBizDataPerms 口径一致）
     *
     * @param sources       用户-角色来源关系
     * @param users         参与组装的用户（已按查询条件过滤）
     * @param fixedBusiness 固定业务（业务→人员方向），空=按角色授权记录展开（人员→业务方向）
     * @param permType      权限点精确筛选，空=不限
     * @return 按用户/业务排序的行列表
     */
    private List<BizPermRow> assembleBizPermRows(List<RoleSource> sources, List<SysUserEntity> users,
                                                 SysBusinessEntity fixedBusiness, String permType) {
        var roleIds = sources.stream().map(RoleSource::roleId).distinct().toList();
        if (users.isEmpty() || roleIds.isEmpty()) {
            return List.of();
        }
        var roleNames = db.queryable(SysRoleEntity.class).where(r -> {
            r.id().in(roleIds);
            r.enable().eq(true);
        }).toList().stream().collect(Collectors.toMap(Entity::getId, SysRoleEntity::getName));
        var bizPerms = db.queryable(SysRoleBizPermEntity.class).where(bp -> {
            bp.roleId().in(roleIds);
            if (fixedBusiness != null) {
                bp.businessId().eq(fixedBusiness.getId());
            }
        }).toList();
        if (roleNames.isEmpty() || bizPerms.isEmpty()) {
            return List.of();
        }
        var businessNames = db.queryable(SysBusinessEntity.class)
                .where(b -> b.id().in(bizPerms.stream().map(SysRoleBizPermEntity::getBusinessId).distinct().toList()))
                .toList().stream().collect(Collectors.toMap(Entity::getId, SysBusinessEntity::getName));
        var userMap = users.stream().collect(Collectors.toMap(Entity::getId, u -> u));
        var rows = new ArrayList<BizPermRow>();
        for (var source : sources) {
            var roleName = roleNames.get(source.roleId());
            var user = userMap.get(source.userId());
            if (roleName == null || user == null) {
                continue;
            }
            for (var bizPerm : bizPerms) {
                if (!bizPerm.getRoleId().equals(source.roleId()) || StringUtils.isEmpty(bizPerm.getPerms())
                        || (permType != null && !hasPermType(bizPerm.getPerms(), permType))) {
                    continue;
                }
                var row = new BizPermRow();
                row.setUserId(user.getId());
                row.setAccount(user.getAccount());
                row.setName(user.getName());
                row.setBusinessId(bizPerm.getBusinessId());
                row.setBusinessName(businessNames.getOrDefault(bizPerm.getBusinessId(), String.valueOf(bizPerm.getBusinessId())));
                row.setRoleName(roleName);
                row.setPerms(bizPerm.getPerms());
                row.setPermLabels(permType == null ? bizPermLabels(bizPerm.getPerms()) : bizPermLabels(permType));
                StringBuilder chain;
                if (fixedBusiness != null) {
                    // 业务→人员方向：业务⇒角色⇒[岗位]⇒用户，与菜单→用户对应分支的链路方向一致；全局角色按菜单口径称「通用角色」
                    chain = new StringBuilder("业务[").append(row.getBusinessName()).append("][")
                            .append(bizPermLabels(row.getPerms())).append("] ⇒ ");
                    chain.append("全局角色".equals(source.via()) ? "通用角色[" : "角色[").append(roleName).append("]");
                    if (source.via() != null && source.via().startsWith("岗位")) {
                        chain.append(" ⇒ ").append(source.via());
                    }
                    chain.append(" ⇒ 用户[").append(user.getAccount()).append(",").append(user.getName()).append("]");
                } else {
                    chain = new StringBuilder("人员[").append(user.getAccount()).append(",").append(user.getName()).append("]");
                    if (source.via() != null) {
                        chain.append(" ⇒ ").append(source.via());
                    }
                    chain.append(" ⇒ 角色[").append(roleName).append("] ⇒ 业务[").append(row.getBusinessName()).append("]");
                }
                row.setSourceName(chain.toString());
                rows.add(row);
            }
        }
        rows.sort(Comparator.comparing(BizPermRow::getUserId).thenComparing(BizPermRow::getBusinessId));
        return rows;
    }

    /**
     * 将业务权限码串转换为中文标签串（如 "page,get" → "列表|详情"），未知码原样保留
     *
     * @param perms 业务权限码串（英文逗号分隔，取值见 Perms.BIZ_PERM_TYPE_* 常量）
     * @return 中文标签串（"|"分隔），入参为空时返回空串
     */
    private static String bizPermLabels(String perms) {
        if (StringUtils.isEmpty(perms)) {
            return "";
        }
        return Arrays.stream(perms.split(",")).map(String::trim).filter(StringUtils::isNotEmpty).map(code -> switch (code) {
            case Perms.BIZ_PERM_TYPE_PAGE -> "列表";
            case Perms.BIZ_PERM_TYPE_GET -> "详情";
            case Perms.BIZ_PERM_TYPE_START -> "发起";
            case Perms.BIZ_PERM_TYPE_FLOW_EDIT -> "编辑";
            case Perms.BIZ_PERM_TYPE_DELETE -> "删除";
            default -> code;
        }).collect(Collectors.joining("|"));
    }

    /**
     * 判断权限码串是否包含指定权限点（逗号切分后精确匹配，避免 edit 误命中 flowEdit）
     *
     * @param perms    权限码串（英文逗号分隔）
     * @param permType 目标权限点
     * @return true=包含
     */
    private static boolean hasPermType(String perms, String permType) {
        if (StringUtils.isEmpty(perms) || StringUtils.isEmpty(permType)) {
            return false;
        }
        return Arrays.stream(perms.split(",")).map(String::trim).anyMatch(permType::equals);
    }

    /**
     * 业务权限行内存分页（页码超出数据量时按既有分页口径报错）
     *
     * @param rows  全量行
     * @param query 分页参数
     * @return 分页结果
     */
    private DefaultPageResult<BizPermRow> pagedBizPermRows(List<BizPermRow> rows, BizPermQuery query) {
        int startIndex = (query.getPageNum() - 1) * query.getPageSize();
        if (startIndex > rows.size()) {
            throw new ArgumentException("分页参数错误，超出当前数据量");
        }
        int endIndex = Math.min(startIndex + query.getPageSize(), rows.size());
        return new DefaultPageResult<>(rows.size(), rows.subList(startIndex, endIndex));
    }

    /**
     * 查询启用且未过期的用户（业务权限展示口径：停用/过期用户不持有业务权限）
     *
     * @param account 账号模糊筛选，空=不限
     * @param name    姓名模糊筛选，空=不限
     * @param userId  指定用户ID，空=不限
     * @return 用户列表
     */
    private List<SysUserEntity> activeBizPermUsers(String account, String name, Long userId) {
        return db.queryable(SysUserEntity.class).where(user -> {
            user.enable().eq(true);
            user.or(() -> {
                user.overdueTime().isNull();
                user.overdueTime().gt(LocalDateTime.now());
            });
            if (userId != null) {
                user.id().eq(userId);
            }
            if (StringUtils.isNotEmpty(account)) {
                user.account().like(account);
            }
            if (StringUtils.isNotEmpty(name)) {
                user.name().like(name);
            }
        }).toList();
    }

    @Override
    public List<Long> getDisabledByUser(Long userId) {
        if (userId == null) {
            return List.of();
        } else {
            return db.queryable(SysUserMenuEntity.class)
                    .where(userMenu -> {
                        userMenu.userId().eq(userId);
                        userMenu.type().eq(UserMenuType.PROHIBIT);
                    })
                    .selectColumn(userMenu -> userMenu.menuId()).toList();
        }
    }

    /**
     * 根据用户权限查询所有菜单列表（包括按钮）
     *
     * @return 菜单列表
     */
    @Override
    public MenuPerms getMenuPerms(@NotNull(message = "平台不能为空") MenuPlatform platform) {
        var userInfo = AuthSupport.getUserInfoNotNull();
        var result = new MenuPerms();
        List<SysMenuRouterDTO> menuVoList = getMenuPermsByUser(AuthSupport.getLoginId(), platform);
        if (userInfo.isSuperAdmin()) {
            result.setBtnList(new ArrayList<>(List.of("*")));
        } else {
            List<String> resultBtnList = new ArrayList<>();
            var btnList = menuVoList.stream().filter(i -> i.getType() == MenuType.BTN).map(SysMenuRouterDTO::getPerms).distinct().toList();
            btnList.forEach(item -> resultBtnList.addAll(Arrays.stream(item.split(",")).toList()));
            resultBtnList.addAll(getBizDataPerms(AuthSupport.getLoginId()));//业务数据动态权限码（前端按钮显隐判断依赖此清单，与getBtnList口径一致）
            result.setBtnList(resultBtnList.stream().distinct().toList());
        }
        TreeUtils.build(menuVoList);// 将二维的数组构建成树形结构
        removeEmptyMenuDir(menuVoList);// 删除菜单列表中没有子菜单并且类型是文件夹的
        result.setMenuList(menuVoList);
        result.setIsSuperAdmin(userInfo.isSuperAdmin());
        userInfo.setAuthBtnList(result.getBtnList());
        var permVersion = PermCacheSupport.getPermVersion();
        userInfo.setPermVersion(permVersion);//记录当前权限版本号，供后续判断快照是否过期（管理员账号始终为null，不懒刷新）
        //锁内仅更新最新会话的权限快照字段，保留并发登录/注销写入的 tokens
        AuthSupport.mutateUserInfo(userInfo.getUserId(), latest -> {
            if (latest == null) {
                return null;
            }
            latest.setAuthBtnList(result.getBtnList());
            latest.setPermVersion(permVersion);
            return latest;
        });
        AuthSupport.setUserInfo(userInfo, false);
        return result;
    }

    @Override
    public List<String> getBtnList(@NotNull(message = "用户id不能为空") Long userId) {
        var admin = adminService.getById(userId);
        if (admin != null) {
            return new ArrayList<>(List.of("*"));
        }
        var menuVoList = getMenuPermsByUser(userId);
        List<String> resultBtnList = new ArrayList<>();
        var btnList = menuVoList.stream().filter(i -> i.getType() == MenuType.BTN).map(SysMenuRouterDTO::getPerms).distinct().toList();
        btnList.forEach(item -> resultBtnList.addAll(Arrays.stream(item.split(",")).toList()));
        resultBtnList.addAll(getBizDataPerms(userId));//业务数据动态权限码（按角色业务授权拼接）
        return resultBtnList.stream().distinct().toList();
    }

    /**
     * 查询用户可用的业务数据动态权限码
     * 先查用户角色（人员直连/岗位关联/全局角色，与getRoleCodes口径一致），再按角色业务授权（sys_role_biz_perm）拼接完整权限码
     *
     * @param userId 用户ID
     * @return 动态权限码列表，如 biz:data:4688000000000000:page
     */
    private List<String> getBizDataPerms(Long userId) {
        List<Long> roleIds = getRoleIdsByUserId(userId).stream().map(Long::valueOf).toList();
        if (roleIds.isEmpty()) {
            return new ArrayList<>();
        }
        var bizPermQueryable = db.queryable(SysRoleBizPermEntity.class)
                .where(bizPerm -> bizPerm.roleId().in(roleIds));
        var roleBizPerms = bizPermQueryable.toList();
        List<String> result = new ArrayList<>();
        for (var roleBizPerm : roleBizPerms) {
            if (StringUtils.isEmpty(roleBizPerm.getPerms())) {
                continue;
            }
            for (var type : roleBizPerm.getPerms().split(",")) {
                var trimmed = type.trim();
                //旧值 edit 已下线，仅拼接合法权限点
                if (StringUtils.isNotEmpty(trimmed) && Perms.isValidBizPermType(trimmed)) {
                    result.add(Perms.bizDataPerm(roleBizPerm.getBusinessId(), trimmed));
                }
            }
        }
        return result;
    }

    @Override
    public List<String> getRoleCodes(@NotNull(message = "用户id不能为空") Long userId) {
        //先查出用户所在的岗位，再联查岗位关联的角色（与登录时装载权限的口径一致）
        List<Long> postIds = db.queryable(SysPostEntity.class)
                .leftJoin(SysUserPostEntity.class, (post, userPost) -> post.id().eq(userPost.postId()))
                .where((_, userPost) -> userPost.userId().eq(userId))
                .selectColumn((post, _) -> post.id()).toList();
        return db.queryable(SysRoleEntity.class)
                .leftJoin(SysUserRoleEntity.class, (role, userRole) -> role.id().eq(userRole.roleId()))
                .leftJoin(SysPostRoleEntity.class, (role, _, postRole) -> role.id().eq(postRole.roleId()))
                .where((role, userRole, postRole) -> {
                    role.enable().eq(true);
                    role.or(() -> {
                        userRole.userId().eq(userId);//通过人员直接关联的角色
                        postRole.postId().in(postIds);//通过岗位关联的角色
                        role.global().eq(true);//全局角色，所有人都拥有该角色
                    });
                })
                .selectColumn((role, _, _) -> role.code())
                .distinct()
                .toList();
    }

    @Override
    public List<String> getRoleIdsByUserId(@NotNull(message = "用户id不能为空") Long userId) {
        //与 getRoleCodes 同一查询谓词：人员直连 + 岗位关联 + 全局角色，仅启用角色
        List<Long> postIds = db.queryable(SysPostEntity.class)
                .leftJoin(SysUserPostEntity.class, (post, userPost) -> post.id().eq(userPost.postId()))
                .where((_, userPost) -> userPost.userId().eq(userId))
                .selectColumn((post, _) -> post.id()).toList();
        return db.queryable(SysRoleEntity.class)
                .leftJoin(SysUserRoleEntity.class, (role, userRole) -> role.id().eq(userRole.roleId()))
                .leftJoin(SysPostRoleEntity.class, (role, _, postRole) -> role.id().eq(postRole.roleId()))
                .where((role, userRole, postRole) -> {
                    role.enable().eq(true);
                    role.or(() -> {
                        userRole.userId().eq(userId);
                        postRole.postId().in(postIds);
                        role.global().eq(true);
                    });
                })
                .selectColumn((role, _, _) -> role.id())
                .distinct()
                .toList().stream().map(String::valueOf).toList();
    }

    @Override
    public List<Long> getRoleIdsByCodes(Collection<String> roleCodes) {
        if (roleCodes == null || roleCodes.isEmpty()) {
            return new ArrayList<>();
        }
        return db.queryable(SysRoleEntity.class)
                .where(role -> role.code().in(roleCodes))
                .selectColumn(role -> role.id())
                .toList();
    }

    @Override
    public Map<String, String> getRoleNamesByCodes(Collection<String> roleCodes) {
        if (roleCodes == null || roleCodes.isEmpty()) {
            return Map.of();
        }
        var codes = roleCodes.stream().filter(StringUtils::isNotEmpty).distinct().toList();
        if (codes.isEmpty()) {
            return Map.of();
        }
        var result = new LinkedHashMap<String, String>();
        for (var role : db.queryable(SysRoleEntity.class).where(r -> r.code().in(codes)).toList()) {
            result.put(role.getCode(), role.getName());
        }
        return result;
    }

    @Override
    public Map<String, String> getRoleNames(Collection<String> roleIds) {
        if (roleIds == null || roleIds.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = roleIds.stream().filter(StringUtils::isNotEmpty).map(Long::valueOf).toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        var result = new LinkedHashMap<String, String>();
        for (var role : db.queryable(SysRoleEntity.class).where(r -> r.id().in(ids)).toList()) {
            result.put(String.valueOf(role.getId()), role.getName());
        }
        return result;
    }

    @Override
    public boolean hasDynamicPagePerm(@NotNull(message = "用户id不能为空") Long userId,
                                      @NotNull(message = "动态页面ID不能为空") Long dynamicPageId) {
        //getMenuPermsByUser已带缓存且权限变更时自动失效，此处只做内存过滤，正常情况下不读表
        return getMenuPermsByUser(userId).stream().anyMatch(dto -> MenuType.DYNAMIC_PAGE.equals(dto.getType())
                && dto.getMeta() != null && dynamicPageId.equals(dto.getMeta().getDynamicPageId()));
    }

    /**
     * 清空所有用户的菜单权限查询结果缓存（权限相关数据变更时会自动失效，本方法供手动清理使用）
     */
    @Override
    public void clearPermCache() {
        PermCacheSupport.clearAllMenuPerm();
    }

    /**
     * 清空指定用户的菜单权限查询结果缓存（所有平台）
     *
     * @param userId 用户ID
     */
    @Override
    public void clearPermCache(@NotNull(message = "用户id不能为空") Long userId) {
        PermCacheSupport.clearMenuPerm(userId);
    }

    /**
     * 对用户与某个菜单的权限进行操作（禁用、取消禁用、授权）
     *
     * @param userId 用户ID
     * @param menuId 菜单ID
     * @param type   操作类型
     */
    @Override
    public void operate(@NotNull(message = "用户id不能为空") Long userId,
                        @NotNull(message = "菜单ID不能为空") Long menuId,
                        @NotNull(message = "权限操作类型不能为空") PermOpType type) {
        if (type == PermOpType.PROHIBIT) {// 禁用某个菜单的权限
            if (db.queryable(SysUserMenuEntity.class).where(userMenu -> {
                userMenu.userId().eq(userId);
                userMenu.menuId().eq(menuId);
                userMenu.type().eq(UserMenuType.AUTHORIZE);
            }).any()) {// 如果有直接授予的权限，则取消授予
                db.deletable(SysUserMenuEntity.class).where(userMenu -> {
                    userMenu.userId().eq(userId);
                    userMenu.menuId().eq(menuId);
                    userMenu.type().eq(UserMenuType.AUTHORIZE);
                }).executeRows();
            } else {// 如果没有直接授予的权限则是禁用
                var entity = new SysUserMenuEntity();
                entity.setUserId(userId);
                entity.setMenuId(menuId);
                entity.setType(UserMenuType.PROHIBIT);// 禁用权限
                db.insertable(entity).executeRows();
            }
        } else if (type == PermOpType.CANCEL_PROHIBIT) {// 取消对于某个菜单的权限禁用
            db.deletable(SysUserMenuEntity.class).where(userMenu -> {
                userMenu.userId().eq(userId);
                userMenu.menuId().eq(menuId);
                userMenu.type().eq(UserMenuType.PROHIBIT);
            }).executeRows();
        } else if (type == PermOpType.AUTHORIZE) {// 授予某个菜单的权限
            var entity = db.queryable(SysUserMenuEntity.class).where(userMenu -> {
                userMenu.userId().eq(userId);
                userMenu.menuId().eq(menuId);
                userMenu.type().eq(UserMenuType.AUTHORIZE);
            }).firstOrNull();
            if (entity == null) {
                entity = new SysUserMenuEntity();
                entity.setUserId(userId);
                entity.setMenuId(menuId);
                entity.setType(UserMenuType.AUTHORIZE);
                db.insertable(entity).executeRows();
            }
        } else {
            throw new ArgumentException("未知的操作类型");
        }
    }

    /**
     * 添加菜单的权限来源
     *
     * @param menus 菜单列表
     */
    protected void addMenuPermSource(List<SysMenuDTO> menus) {
        if (menus != null) {
            menus.forEach(menu -> {
                if (menu != null) {
                    if (menu.getAllSource() == null) {
                        menu.setAllSource(new ArrayList<>());
                    }
                    if (StringUtils.isNotEmpty(menu.getSource())) {
                        menu.getAllSource().add(menu.getSource());
                    }
                }
            });
        }
    }

    /**
     * 将某个来源的菜单列表添加到最终的菜单列表中
     * 排除取消权限的，若有多个来源的则合并，权限来源字段体现其多个来源
     *
     * @param from  某个来源的菜单列表
     * @param to    最终的菜单列表
     * @param toDel 待取消权限的菜单ID列表
     */
    protected void mergeMenuList(List<SysMenuDTO> from, List<SysMenuDTO> to, List<Long> toDel) {
        from.stream().filter(i -> !toDel.contains(i.getId()) &&
                        toDel.stream().noneMatch(o -> i.getAncestors() != null && i.getAncestors().contains("," + o + ",")))
                .toList().forEach(menu -> {
                    if (menu.getAllSource() == null) {
                        menu.setAllSource(new ArrayList<>());
                    }
                    // 先找数组中是否已经有了该菜单
                    var menuTo = to.stream().filter(o -> o.getId().equals(menu.getId())).findFirst().orElse(null);
                    if (menuTo == null) {//没有则添加
                        to.add(menu);
                    } else {//已有则增加权限来源
                        if (menuTo.getAllSource() == null) {
                            menuTo.setAllSource(new ArrayList<>());
                        }
                        menuTo.getAllSource().addAll(menu.getAllSource().stream().filter(i -> !menuTo.getAllSource().contains(i)).toList());
                    }
                });
    }

    /**
     * 将某个来源的用户列表添加到最终的用户列表中
     * 排除取消权限的，若有多个来源的则合并，权限来源字段体现其多个来源
     *
     * @param from  某个来源的用户列表
     * @param to    最终的用户列表
     * @param toDel 待取消权限的用户ID列表
     */
    protected <T extends PermUser> void mergeUserList(List<T> from, List<PermUser> to, List<Long> toDel) {
        from.stream().filter(i -> !toDel.contains(i.getId()) &&
                toDel.stream().noneMatch(o -> i.getAncestors() != null && o != null && i.getAncestors().contains("," + o + ","))).toList().forEach(user -> {
            if (user.getAllSource() == null) {
                user.setAllSource(new ArrayList<>());
            }
            // 先找数组中是否已经有了该用户
            var permUser = to.stream().filter(o -> o.getId().equals(user.getId())).findFirst().orElse(null);
            if (permUser == null) {// 没有则添加
                user.getAllSource().add(user.getSourceName());
                to.add(user);
            } else {// 已有则增加权限来源
                if (permUser.getAllSource() == null) {
                    permUser.setAllSource(new ArrayList<>());
                }
                if (!permUser.getAllSource().contains(user.getSourceName())) {
                    permUser.getAllSource().add(user.getSourceName());
                }
            }
        });
    }

    /**
     * 删除菜单列表中没有子菜单并且类型是文件夹的
     *
     * @param list 菜单列表
     */
    protected void removeEmptyMenuDir(List<SysMenuRouterDTO> list) {
        if (ListUtils.isNotEmpty(list)) {
            for (int i = list.size() - 1; i >= 0; i--) {
                var menu = list.get(i);
                if (ListUtils.isEmpty(menu.getChildren())) {
                    if (menu.getType() == MenuType.DIR) {
                        list.remove(i);
                    }
                } else {
                    removeEmptyMenuDir(menu.getChildren());
                }
            }
        }
    }
}
