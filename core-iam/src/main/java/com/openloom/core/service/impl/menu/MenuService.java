package com.openloom.core.service.impl.menu;

import com.openloom.common.exception.*;
import com.openloom.common.utils.AssertUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.common.utils.TreeUtils;
import com.openloom.common.annotation.Lock;
import com.openloom.common.constant.CacheKey;
import com.openloom.common.constant.LockKey;
import com.openloom.core.cache.OpenloomCacheExecutor;
import com.openloom.core.domain.menu.*;
import com.openloom.core.domain.menu.proxy.SysMenuEntityProxy;
import com.openloom.core.service.*;
import com.openloom.core.service.cache.ICacheService;
import com.openloom.core.service.impl.auth.AuthSupport;
import com.openloom.core.service.impl.perm.PermCacheSupport;
import com.openloom.core.service.seed.ISeedImportService;
import com.openloom.core.service.seed.SeedImportSupport;
import com.openloom.core.kernel.dynamicTable.TableSyncProvider;
import lombok.extern.slf4j.XSlf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import com.openloom.common.annotation.Cache;
import com.openloom.common.annotation.CacheRemove;
import org.noear.solon.data.annotation.Transaction;
import org.noear.solon.validation.annotation.NotNull;
import org.noear.solon.validation.annotation.Valid;
import org.noear.solon.validation.annotation.Validated;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import com.openloom.core.service.dept.IDeptService;
import com.openloom.core.service.menu.IMenuService;
import com.openloom.core.service.perm.IPermService;
import com.openloom.core.service.post.IPostService;
import com.openloom.core.service.role.IRoleService;
import com.openloom.core.service.user.IUserService;

@Component
@XSlf4j
@Valid
public class MenuService extends BaseService<SysMenuEntity, SysMenuEntityProxy> implements IMenuService, TableSyncProvider, ISeedImportService {
    /**
     * 移动端「消息」菜单的固定主键（种子中显式指定，各环境一致）
     */
    private static final long MESSAGE_MENU_ID = 469955781568424962L;
    /**
     * 「消息」菜单旧形态指向的占位动态页面主键
     */
    private static final long MESSAGE_PLACEHOLDER_PAGE_ID = 469955633462864898L;
    /**
     * 「消息」菜单新形态的组件路径（相对 src/views，不含扩展名）
     */
    private static final String MESSAGE_COMPONENT = "/mobile/message/index";

    @Inject
    protected IPermService permService;
    @Inject
    protected IRoleService roleService;
    @Inject
    protected IDeptService deptService;
    @Inject
    protected IUserService userService;
    @Inject
    protected IPostService postService;
    @Inject
    protected MenuService self;
    @Inject
    protected ICacheService cacheService;
    protected final String businessName = "菜单";

    /**
     * 新增或更新菜单
     *
     * @param sysMenu 菜单实体
     */
    @Override
    @Transaction
    @Lock(value = LockKey.MENU_EDIT, name = businessName)
    @CacheRemove(tags = CacheKey.MENU_TAG)
    public void addOrUpdate(SysMenuEntity sysMenu) {
        AssertUtils.notNull(sysMenu, "菜单不能为空！");
        //检查父级菜单是否存在
        if (sysMenu.getParentId() != null && !query().whereById(sysMenu.getParentId()).any()) {
            throw new MenuNotFoundException(sysMenu.getParentId());
        }
        /*if (sysMenu.getType().equals(MenuType.DIR)) {
            if (StringUtils.isEmpty(sysMenu.getRedirect())) {
                throw new ArgumentException("菜单类型为目录时重定向字段不能为空");
            }
        }*/
        if (sysMenu.getId() == null) {//新增
            if (!MenuType.BTN.equals(sysMenu.getType()) && query(menu -> menu.path().eq(sysMenu.getPath())).any()) {
                throw new ArgumentException("路由地址[" + sysMenu.getPath() + "]已存在");
            }
            if (insert(sysMenu) == 0) {
                throw new InsertException();
            }
        } else {//更新
            if (!MenuType.BTN.equals(sysMenu.getType()) && query(menu -> {
                menu.path().eq(sysMenu.getPath());
                menu.id().ne(sysMenu.getId());
            }).any()) {
                throw new ArgumentException("路由地址[" + sysMenu.getPath() + "]已存在");
            }
            var oldEntity = queryById(sysMenu.getId());
            if (oldEntity == null) {
                throw new MenuNotFoundException(sysMenu.getId());
            }
            //停用菜单
            if (oldEntity.getEnable() && sysMenu.getEnable() != null && !sysMenu.getEnable()) {
                var redirectMenu = query(menu -> menu.redirect().eq(oldEntity.getPath())).firstOrNull();
                if (redirectMenu != null && !redirectMenu.getId().equals(oldEntity.getId())) {
                    throw new NotAllowedException("该菜单为目录[" + redirectMenu.getTitle() + "]的重定向地址，不允许停用！");
                }
            }
            if (update(sysMenu) == 0) {
                throw new InsertException();
            }
            setAncestors(sysMenu);
        }
    }

    /**
     * 删除菜单
     *
     * @param id 菜单ID
     */
    @Override
    @Lock(value = LockKey.MENU_EDIT, name = businessName)
    @CacheRemove(tags = CacheKey.MENU_TAG)
    public void delete(@NotNull(message = "id不能为空") Long id) {
        var entity = queryById(id);
        if (entity == null) {
            throw new MenuNotFoundException(id);
        }
        if (query().where(menu -> menu.parentId().eq(id)).any()) {
            throw new NotAllowedException("该菜单还有子菜单或权限按钮，不允许删除！");
        }
        //判断该菜单是否为某个目录的重定向地址
        if (StringUtils.isNotEmpty(entity.getPath())) {
            var redirectMenu = query(menu -> menu.redirect().eq(entity.getPath())).firstOrNull();
            if (redirectMenu != null && !redirectMenu.getId().equals(id)) {
                throw new NotAllowedException("该菜单为目录[" + redirectMenu.getTitle() + "]的重定向地址，不允许删除！");
            }
        }
        var msg = checkMenuAssociation(id);
        if (!msg.isEmpty()) {
            throw new NotAllowedException(msg + "<br/>不允许删除");
        }
        if (deleteById(id) == 0) {
            throw new DeleteException();
        }
    }

    /**
     * 更改菜单状态
     *
     * @param id     菜单ID
     * @param enable 是否启用
     */
    @Override
    @CacheRemove(tags = CacheKey.MENU_TAG)
    public void changeStatus(@NotNull(message = "id不能为空") Long id, @NotNull(message = "是否禁用不能为空") Boolean enable) {
        var entity = queryById(id);
        if (entity == null) {
            throw new MenuNotFoundException(id);
        }
        //如果是停用则判断该菜单是否为某个目录的重定向地址
        if (!enable) {
            var redirectMenu = query(menu -> menu.redirect().eq(entity.getPath())).firstOrNull();
            if (redirectMenu != null && !redirectMenu.getId().equals(id)) {
                throw new NotAllowedException("该菜单为目录[" + redirectMenu.getTitle() + "]的重定向地址，不允许停用！");
            }
        }
        updatable()
                .setColumns(menu -> menu.enable().set(enable))
                .where(menu -> menu.or(() -> {
                    menu.id().eq(id);
                    //所有子菜单/按钮（祖籍串首尾带逗号，like(",id,")精确分段匹配）
                    menu.ancestors().like("," + id + ",");
                }))
                .executeRows();
    }

    /**
     * 查询菜单树
     *
     * @return 菜单树
     */
    @Override
    public List<SysMenuDTO> getTree(@Validated MenuQuery query) {
        if (query != null && query.getUserId() != null && query.getUserId().equals(0L)) {
            return List.of();
        }
        var userInfo = AuthSupport.getUserInfo();
        // 查询所有菜单
        var allMenuList = query(menu -> {
            if (userInfo != null && !userInfo.isSuperAdmin()) {// 如果不是超级管理员，过滤掉系统菜单
                menu.isSystem().eq(false);
            }
        }).orderBy(menu -> menu.sort().asc()).select(SysMenuDTO.class).toList();
        // 查询筛选后的菜单
        var sysMenuList = query(menu -> {
            if (query != null) {
                menu.path().like(query.getPath());
                menu.title().like(query.getTitle());
                menu.component().like(query.getComponent());
                menu.perms().like(query.getPerms());
                menu.type().eq(query.getType());
                menu.platform().eq(query.getPlatform());
                menu.isHide().eq(query.getIsHide());
                if (userInfo != null && !userInfo.isSuperAdmin()) {// 如果不是超级管理员，过滤掉系统菜单
                    menu.isSystem().eq(false);
                }
                menu.enable().eq(query.getEnable());
                if (query.getUserId() != null) {
                    menu.id().in(permService.getMenuPermsByUser(query.getUserId(), query.getPlatform()).stream().map(SysMenuRouterDTO::getId).distinct().toList());
                }
            }
        }).orderBy(menu -> menu.sort().asc()).select(SysMenuDTO.class).toList();
        // 需要在查询结果中增加的菜单id列表，主要是查询出的菜单可能不是一级菜单，为了保持前端显示正确的树形结构，需要把它的所有上级菜单都加上
        var addList = new ArrayList<Long>();
        // 遍历判断需要增加的菜单Id
        sysMenuList.forEach(item -> addList.addAll(TreeUtils.getParentIds(allMenuList, item)));
        // 将数据库中查询到的筛选后的菜单跟它的所有上级菜单合并，用ArrayList包装是因为stream的toList返回的数组是无法进行remove操作的，会报错
        var result = new ArrayList<>(allMenuList.stream().filter(i ->
                sysMenuList.stream().anyMatch(item -> item.getId().equals(i.getId())) ||
                        addList.contains(i.getId())).toList());
        // 将一维的菜单数组构建成前端的树形结构
        TreeUtils.build(result);
        return result;
    }

    @Override
    public Integer getMaxSort(MenuPlatform platform, Long parentId) {
        //顶级菜单的 parentId 在库中为 null，不能用 eq(null)（生成的SQL是 "parent_id" = ?，永远查不到）
        var top = query(menu -> {
            menu.platform().eq(platform);
            if (parentId == null) {
                menu.parentId().isNull();
            } else {
                menu.parentId().eq(parentId);
            }
        }).orderBy(menu -> menu.sort().desc()).firstOrNull();
        return top == null || top.getSort() == null ? 0 : top.getSort();
    }

    @Override
    public List<SysSimpleMenuDTO> getSimpleTree(MenuPlatform platform) {
        var userInfo = AuthSupport.getUserInfo();
        return self.getSimpleTree(userInfo == null || userInfo.isSuperAdmin(), platform);
    }

    @Cache(key = CacheKey.MENU + "simpleTree_${isSuperAdmin}_${platform}", tags = CacheKey.MENU_TAG)
    public List<SysSimpleMenuDTO> getSimpleTree(Boolean isSuperAdmin, MenuPlatform platform) {
        var allMenuList = query(menu -> {
            if (!isSuperAdmin) {// 如果不是超级管理员，过滤掉系统菜单
                menu.isSystem().eq(false);
            }
            if (platform != null) {
                menu.platform().eq(platform);
            }
        }).orderBy(menu -> menu.sort().asc()).select(SysSimpleMenuDTO.class).toList();
        allMenuList.forEach(menu -> menu.setName(menu.getTitle()));
        // 构建成Tree列表后返回
        TreeUtils.build(allMenuList);
        return allMenuList;
    }

    @Override
    @Cache(key = CacheKey.MENU + "dyPageId:${dyPageId}", tags = CacheKey.MENU_TAG)
    public SysMenuDTO getMenuByDyPageId(@NotNull(message = "动态页面ID不能为空") Long dyPageId) {
        return query(menu -> menu.dynamicPageId().eq(dyPageId)).select(SysMenuDTO.class).firstOrNull();
    }

    /**
     * 检查菜单与部门、岗位、角色、人员的关联关系
     *
     * @param menuId 菜单ID
     * @return 错误信息
     */
    protected String checkMenuAssociation(Long menuId) {
        var msg = "";
        var roles = roleService.getListByMenu(menuId);
        if (!roles.isEmpty()) {
            msg += "该菜单有角色关联["
                    + String.join(",", roles.stream().map(role -> role.getCode() + "|" + role.getName()).toList())
                    + "]";
        }
        var depts = deptService.getListByMenu(menuId);
        if (!depts.isEmpty()) {
            if (!msg.isEmpty()) {
                msg += "<br/>";
            }
            msg += "该菜单有部门关联["
                    + String.join(",", depts.stream().map(dept -> dept.getCode() + "|" + dept.getName()).toList())
                    + "]";
        }
        var posts = postService.getListByMenu(menuId);
        if (!posts.isEmpty()) {
            if (!msg.isEmpty()) {
                msg += "<br/>";
            }
            msg += "该菜单有岗位关联["
                    + String.join(",", posts.stream().map(post -> post.getCode() + "|" + post.getName()).toList())
                    + "]";
        }
        var users = userService.getListByMenu(menuId);
        if (!users.isEmpty()) {
            if (!msg.isEmpty()) {
                msg += "<br/>";
            }
            msg += "该菜单有用户关联["
                    + String.join(",", users.stream().map(user -> user.getAccount() + "|" + user.getName()).toList())
                    + "]";
        }
        return msg;
    }

    @Override
    public Set<Class<?>> seedEntityTypes() {
        return Set.of(SysMenuEntity.class);
    }

    @Override
    public int importSeed(Class<?> entityType, Collection<?> rows) {
        SeedImportSupport.checkEntityType(this, entityType);
        if (rows == null || rows.isEmpty()) {
            return 0;
        }
        int inserted = (int) insertSeed(rows);
        afterTranCommit(this::clearMenuSeedCache);
        return inserted;
    }

    @Override
    public int upgradeLegacyMessageMenu() {
        var rows = db.updatable(type)
                .setColumns(menu -> {
                    menu.type().set(MenuType.MENU);
                    menu.component().set(MESSAGE_COMPONENT);
                    menu.dynamicPageId().setNull();
                })
                .where(menu -> {
                    menu.id().eq(MESSAGE_MENU_ID);
                    menu.type().eq(MenuType.DYNAMIC_PAGE);
                    menu.dynamicPageId().eq(MESSAGE_PLACEHOLDER_PAGE_ID);
                })
                .executeRows();
        if (rows > 0) {
            afterTranCommit(this::clearMenuSeedCache);
        }
        return (int) rows;
    }

    /**
     * 种子导入/存量修正后的缓存失效：清菜单树缓存、清全部用户菜单权限缓存并推进权限版本号
     * 不走 {@code @CacheRemove} 与 PermCacheSupport 静态引用，避免启动期异步回填尚未就绪时静默跳过
     */
    private void clearMenuSeedCache() {
        OpenloomCacheExecutor.remove(cacheService, null, CacheKey.MENU_TAG);
        PermCacheSupport.clearAllMenuPerm(cacheService);
        PermCacheSupport.bumpPermVersion(cacheService);
    }

    /**
     * 启动同步的表清单（判存建表；已存在则比对索引并补列）
     */
    public static final Class<?>[] SYNC_TABLES = {SysMenuEntity.class};

    @Override
    public Class<?>[] syncTables() {
        return SYNC_TABLES;
    }
}
