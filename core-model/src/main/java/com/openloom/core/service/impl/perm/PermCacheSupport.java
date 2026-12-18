package com.openloom.core.service.impl.perm;

import com.openloom.common.utils.BeanUtils;
import com.openloom.common.utils.ThreadUtils;
import com.openloom.common.constant.CacheKey;
import com.openloom.core.domain.dept.SysDeptEntity;
import com.openloom.core.domain.dept.SysDeptMenuEntity;
import com.openloom.core.domain.menu.MenuPlatform;
import com.openloom.core.domain.menu.SysMenuEntity;
import com.openloom.core.domain.post.SysPostDeptEntity;
import com.openloom.core.domain.post.SysPostEntity;
import com.openloom.core.domain.post.SysPostMenuEntity;
import com.openloom.core.domain.post.SysPostRoleEntity;
import com.openloom.core.domain.role.SysRoleBizPermEntity;
import com.openloom.core.domain.role.SysRoleEntity;
import com.openloom.core.domain.role.SysRoleMenuEntity;
import com.openloom.core.domain.user.SysAdminEntity;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.domain.user.SysUserMenuEntity;
import com.openloom.core.domain.user.SysUserPostEntity;
import com.openloom.core.domain.user.SysUserRoleEntity;
import com.openloom.core.service.cache.ICacheService;
import lombok.extern.slf4j.XSlf4j;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import com.openloom.core.service.perm.IPermService;

/**
 * 权限缓存工具类
 * 负责用户菜单权限查询结果缓存的失效与全局权限版本号的维护
 * 供{@link com.openloom.core.interceptor.EasyQueryEntityExpressionExecutor}在权限相关数据写入后调用，
 * 以及{@link com.openloom.core.service.perm.IPermService}读写权限缓存时使用
 */
@XSlf4j
public class PermCacheSupport {
    private static ICacheService cacheService;
    //延迟双删的第二次删除延迟时长（毫秒），用于覆盖事务提交窗口期内并发读重新缓存旧数据的情况
    private static final long DOUBLE_DELETE_DELAY = 1000;

    static {
        BeanUtils.getBeanAsync(ICacheService.class, bean -> cacheService = bean);
    }

    private PermCacheSupport() {
    }

    /**
     * 会影响用户权限的实体类集合（用户、超级管理员、菜单、角色、岗位、部门主表及其关联表、角色业务授权表）
     */
    private static final Set<Class<?>> PERM_ENTITY_SET = Set.of(SysUserEntity.class, SysAdminEntity.class,
            SysMenuEntity.class, SysRoleEntity.class, SysPostEntity.class, SysDeptEntity.class,
            SysUserRoleEntity.class, SysUserPostEntity.class, SysUserMenuEntity.class,
            SysRoleMenuEntity.class, SysRoleBizPermEntity.class, SysPostMenuEntity.class, SysPostRoleEntity.class,
            SysPostDeptEntity.class, SysDeptMenuEntity.class);

    /**
     * 用户维度的权限实体类集合，这些实体的对象中可直接提取出受影响的用户ID，从而精准失效
     */
    private static final Set<Class<?>> USER_SCOPED_ENTITY_SET = Set.of(SysUserMenuEntity.class,
            SysUserRoleEntity.class, SysUserPostEntity.class, SysUserEntity.class, SysAdminEntity.class);

    /**
     * 判断实体类是否是权限相关的实体类
     *
     * @param entityClass 实体类
     * @return 是否是权限相关的实体类
     */
    public static boolean isPermEntity(Class<?> entityClass) {
        return entityClass != null && PERM_ENTITY_SET.contains(entityClass);
    }

    /**
     * 获取用户菜单权限查询结果的缓存key
     *
     * @param userId   用户ID
     * @param platform 平台，为null表示不限平台
     * @return 缓存key
     */
    public static String getMenuPermKey(Long userId, MenuPlatform platform) {
        return CacheKey.PERM_MENU + userId + ":" + (platform == null ? "all" : platform.name());
    }

    /**
     * 获取当前的全局权限版本号
     *
     * @return 版本号，从未发生过权限变更时为null
     */
    public static String getPermVersion() {
        if (cacheService == null) {
            return null;
        }
        return cacheService.getString(CacheKey.PERM_VERSION);
    }

    /**
     * 更新全局权限版本号（权限数据发生变更时调用）
     * 各登录用户信息中的权限快照记录了计算时的版本号，与此处不一致时会在下次权限判断时懒刷新
     */
    public static void bumpPermVersion() {
        bumpPermVersion(cacheService);
    }

    /**
     * 更新全局权限版本号（使用显式缓存服务，避免启动期静态引用尚未就绪时静默跳过）
     *
     * @param cacheService 缓存服务
     */
    public static void bumpPermVersion(ICacheService cacheService) {
        if (cacheService == null) {
            return;
        }
        try {
            cacheService.store(CacheKey.PERM_VERSION, String.valueOf(System.currentTimeMillis()));
        } catch (Exception e) {
            log.error("==> 更新权限版本号出错", e);
        }
    }

    /**
     * 清空所有用户的菜单权限缓存
     */
    public static void clearAllMenuPerm() {
        clearAllMenuPerm(cacheService);
    }

    /**
     * 清空所有用户的菜单权限缓存（使用显式缓存服务，避免启动期静态引用尚未就绪时静默跳过）
     *
     * @param cacheService 缓存服务
     */
    public static void clearAllMenuPerm(ICacheService cacheService) {
        if (cacheService == null) {
            return;
        }
        try {
            cacheService.removeKeys(CacheKey.PERM_MENU + "*");
        } catch (Exception e) {
            log.error("==> 清空权限缓存出错", e);
        }
    }

    /**
     * 清空指定用户的菜单权限缓存（所有平台）
     *
     * @param userId 用户ID
     */
    public static void clearMenuPerm(Long userId) {
        if (cacheService == null || userId == null) {
            return;
        }
        try {
            cacheService.removeKeys(CacheKey.PERM_MENU + userId + ":*");
        } catch (Exception e) {
            log.error("==> 清空用户[{}]的权限缓存出错", userId, e);
        }
    }

    /**
     * 权限相关实体被写入（增/删/改）后的失效处理入口
     * 能从实体对象中提取出用户ID的则精准失效该用户的缓存，否则整体清空权限缓存区
     * 同时更新全局权限版本号，并延迟二次删除以防事务提交窗口期内并发读重新缓存了旧数据
     *
     * @param entityClass 被写入的实体类
     * @param entities    被写入的实体对象列表，表达式方式的更新/删除时为null
     */
    public static void notifyPermEntityChanged(Class<?> entityClass, List<?> entities) {
        try {
            if (!isPermEntity(entityClass)) {
                return;
            }
            var userIds = extractUserIds(entityClass, entities);
            if (userIds != null) {//精准失效受影响用户的缓存
                userIds.forEach(PermCacheSupport::clearMenuPerm);
            } else {//无法确定受影响的用户则整体清空
                clearAllMenuPerm();
            }
            bumpPermVersion();
            //延迟双删：防止事务尚未提交时并发读把旧数据重新写入缓存；
            //缓存为集群共享缓存，写节点一次清理即对全部节点生效；写节点在延迟窗口内宕机时，
            //由全局权限版本号兜底（各节点权限判断发现版本不一致会懒刷新快照）
            ThreadUtils.runDelay(() -> {
                if (userIds != null) {
                    userIds.forEach(PermCacheSupport::clearMenuPerm);
                } else {
                    clearAllMenuPerm();
                }
            }, DOUBLE_DELETE_DELAY);
        } catch (Exception e) {
            //失效出错只记日志，不影响业务写入
            log.error("==> 权限缓存失效处理出错", e);
        }
    }

    /**
     * 尝试从实体对象列表中提取受影响的用户ID
     *
     * @param entityClass 实体类
     * @param entities    实体对象列表，为null或空则返回null表示无法提取
     * @return 受影响的用户ID列表，无法提取时返回null（调用方应整体清空权限缓存）
     */
    private static List<Long> extractUserIds(Class<?> entityClass, List<?> entities) {
        if (entities == null || entities.isEmpty() || !USER_SCOPED_ENTITY_SET.contains(entityClass)) {
            return null;
        }
        var userIds = new ArrayList<Long>();
        for (var entity : entities) {
            Long userId = null;
            if (entity instanceof SysUserMenuEntity e) {
                userId = e.getUserId();
            } else if (entity instanceof SysUserRoleEntity e) {
                userId = e.getUserId();
            } else if (entity instanceof SysUserPostEntity e) {
                userId = e.getUserId();
            } else if (entity instanceof SysUserEntity e) {
                userId = e.getId();
            } else if (entity instanceof SysAdminEntity e) {
                userId = e.getId();
            }
            if (userId == null) {//有任何一个实体提取不到用户ID则放弃精准失效
                return null;
            }
            userIds.add(userId);
        }
        return userIds.stream().distinct().toList();
    }
}
