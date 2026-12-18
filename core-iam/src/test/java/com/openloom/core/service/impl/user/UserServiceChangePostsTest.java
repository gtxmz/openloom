package com.openloom.core.service.impl.user;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.api.proxy.entity.select.EntityQueryable;
import com.openloom.common.domain.common.BusinessType;
import com.openloom.common.exception.ArgumentException;
import com.openloom.core.domain.post.SysPostEntity;
import com.openloom.core.domain.user.SysUserEntity;
import com.openloom.core.domain.user.SysUserPostEntity;
import com.openloom.core.event.user.UserPostEvent;
import com.openloom.core.listener.LockedVoidListener;
import com.openloom.core.service.event.IEventBusService;
import com.openloom.core.service.cache.ILockService;
import com.openloom.core.service.post.IPostService;
import com.openloom.core.support.UnsafeAllocator;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.user.UserService;

/**
 * 审批回写专用受控岗位变更（UserService.changeUserPosts）的行为钉子。
 *
 * <p>钉住完整集替换语义：postIds 为目标岗位全集（空集=清空）、主岗必属全集、
 * 无效岗位ID与不存在用户直接拒绝；差分与人工编辑同源——新增与删除分别发布
 * UserPostEvent(ADD/DELETE)、仅主岗翻转走按库中行ID的行级更新且不发事件、
 * 目标集与现状一致时零写入零事件。</p>
 *
 * <p>项目无 Mockito：{@link UnsafeAllocator} 绕过 BaseService 构造器的容器数据源获取，
 * 反射注入 db/type（BaseService）与 lockService/postService/eventBusService 桩
 * （先例 BizDesignEncryptedFieldTest）；lockService 桩直接同步执行
 * LockedVoidListener，校验失败异常照常向调用方传播。</p>
 */
class UserServiceChangePostsTest {

    @Test
    void addAppendsMissingPostsAndPublishesAddEvent() throws Exception {
        var captured = new Captured();
        var service = fixture(true, List.of(), Set.of(10L, 20L), captured);
        service.changeUserPosts(7L, List.of(10L, 20L), 20L);
        // 空库补两条：目标集保序，主岗标记落在20
        assertEquals(1, captured.inserted.size());
        var added = captured.inserted.getFirst();
        assertEquals(2, added.size());
        assertEquals(7L, added.get(0).getUserId());
        assertEquals(10L, added.get(0).getPostId());
        assertFalse(added.get(0).getMainPost());
        assertEquals(20L, added.get(1).getPostId());
        assertTrue(added.get(1).getMainPost());
        assertTrue(captured.deleted.isEmpty());
        assertTrue(captured.mainPostUpdateIds.isEmpty());
        // ADD 事件发布同一批新增行
        assertEquals(1, captured.events.size());
        var event = (UserPostEvent) captured.events.getFirst();
        assertEquals(BusinessType.ADD, event.type());
        assertEquals(added, event.userPostList());
    }

    @Test
    void deleteRemovesPostsAbsentFromTargetAndPublishesDeleteEvent() throws Exception {
        var rows = List.of(postRow(1001L, 7L, 10L, true), postRow(1002L, 7L, 20L, false));
        var captured = new Captured();
        var service = fixture(true, rows, Set.of(10L), captured);
        service.changeUserPosts(7L, List.of(10L), 10L);
        // 目标集外的20被删，删的是库中原行
        assertEquals(1, captured.deleted.size());
        var removed = captured.deleted.getFirst();
        assertEquals(1, removed.size());
        assertSame(rows.get(1), removed.getFirst());
        assertTrue(captured.inserted.isEmpty());
        // 10仍为主岗：无行级更新
        assertTrue(captured.mainPostUpdateIds.isEmpty());
        assertEquals(1, captured.events.size());
        var event = (UserPostEvent) captured.events.getFirst();
        assertEquals(BusinessType.DELETE, event.type());
        assertEquals(removed, event.userPostList());
    }

    @Test
    void mainPostSwitchUpdatesExistingRowsWithoutEvents() throws Exception {
        var rows = List.of(postRow(1001L, 7L, 10L, true), postRow(1002L, 7L, 20L, false));
        var captured = new Captured();
        var service = fixture(true, rows, Set.of(10L, 20L), captured);
        service.changeUserPosts(7L, List.of(10L, 20L), 20L);
        // 主岗从10翻到20：两行按库中行ID走行级更新，无增删、不发事件
        assertEquals(List.of(1001L, 1002L), captured.mainPostUpdateIds);
        assertTrue(captured.inserted.isEmpty());
        assertTrue(captured.deleted.isEmpty());
        assertTrue(captured.events.isEmpty());
    }

    @Test
    void emptyPostIdsClearsAllPosts() throws Exception {
        var rows = List.of(postRow(1001L, 7L, 10L, true), postRow(1002L, 7L, 20L, false));
        var captured = new Captured();
        var service = fixture(true, rows, Set.of(10L, 20L), captured);
        service.changeUserPosts(7L, List.of(), null);
        // 空集=清空：全部现有岗位进删除批，主岗参数可为null
        assertEquals(1, captured.deleted.size());
        assertEquals(2, captured.deleted.getFirst().size());
        assertTrue(captured.inserted.isEmpty());
        assertEquals(1, captured.events.size());
        assertEquals(BusinessType.DELETE, ((UserPostEvent) captured.events.getFirst()).type());
    }

    @Test
    void mainPostNotInTargetsRejected() throws Exception {
        var captured = new Captured();
        var service = fixture(true, List.of(), Set.of(10L), captured);
        // 目标集非空时主岗必填
        var nullMain = assertThrows(ArgumentException.class,
                () -> service.changeUserPosts(7L, List.of(10L), null));
        assertEquals("主岗位不能为空", nullMain.getMessage());
        // 主岗必须属于目标集
        var outside = assertThrows(ArgumentException.class,
                () -> service.changeUserPosts(7L, List.of(10L), 20L));
        assertEquals("主岗位必须属于所选岗位", outside.getMessage());
        assertTrue(captured.inserted.isEmpty());
        assertTrue(captured.events.isEmpty());
    }

    @Test
    void unknownPostIdRejected() throws Exception {
        var captured = new Captured();
        var service = fixture(true, List.of(), Set.of(10L), captured);
        // 99不在有效岗位集合中：整单拒绝，零写入
        var error = assertThrows(ArgumentException.class,
                () -> service.changeUserPosts(7L, List.of(10L, 99L), 10L));
        assertEquals("存在无效的岗位ID", error.getMessage());
        assertTrue(captured.inserted.isEmpty());
        assertTrue(captured.deleted.isEmpty());
        assertTrue(captured.events.isEmpty());
    }

    @Test
    void identicalPostsProduceNoWritesAndNoEvents() throws Exception {
        var rows = List.of(postRow(1001L, 7L, 10L, true), postRow(1002L, 7L, 20L, false));
        var captured = new Captured();
        var service = fixture(true, rows, Set.of(10L, 20L), captured);
        service.changeUserPosts(7L, List.of(10L, 20L), 10L);
        // 目标集与现状一致：无写入、无事件
        assertTrue(captured.inserted.isEmpty());
        assertTrue(captured.deleted.isEmpty());
        assertTrue(captured.mainPostUpdateIds.isEmpty());
        assertTrue(captured.events.isEmpty());
    }

    @Test
    void missingUserRejected() throws Exception {
        var captured = new Captured();
        var service = fixture(false, List.of(), Set.of(10L), captured);
        var error = assertThrows(ArgumentException.class,
                () -> service.changeUserPosts(7L, List.of(10L), 10L));
        assertEquals("用ID[7]不存在", error.getMessage());
        assertTrue(captured.events.isEmpty());
    }

    /**
     * 装配被测实例：{@link UnsafeAllocator} 绕过构造器 + 反射注入数据源、泛型类型与服务桩
     *
     * @param userExists   用户存在性桩结果（query(SysUserEntity).whereById(...).any()）
     * @param dbPostList   库中现存岗位关联行
     * @param validPostIds 有效岗位ID集合（postService.getListByIds 按该集合过滤）
     * @param captured     桩捕获容器
     * @return 被测实例
     * @throws Exception 反射注入失败
     */
    private static UserService fixture(boolean userExists, List<SysUserPostEntity> dbPostList,
                                       Set<Long> validPostIds, Captured captured) throws Exception {
        // UserService 继承 BaseService，构造器经 DbUtils 从 Solon 容器取数据源（单测无容器必 NPE），故绕过构造器直接分配实例；
        // 子类覆写事务判定为无事务，避免无容器时 TranUtils 静态初始化失败
        var service = UnsafeAllocator.allocate(TestUserService.class);
        setField(service, "type", SysUserEntity.class);
        setField(service, "db", stubDb(userExists, dbPostList, captured));
        setField(service, "lockService", stubLock());
        setField(service, "postService", stubPost(validPostIds));
        setField(service, "eventBusService", stubEventBus(captured.events));
        return service;
    }

    /**
     * 数据源桩：queryable 按实体分叉（用户存在性 / 岗位行），
     * updatable 记录行级更新ID，insertable/deletable 捕获写入批次
     *
     * @param userExists 用户存在性桩结果
     * @param dbPostList 岗位行查询结果
     * @param captured   桩捕获容器
     * @return 数据源桩
     */
    private static EasyEntityQuery stubDb(boolean userExists, List<SysUserPostEntity> dbPostList, Captured captured) {
        return proxy(EasyEntityQuery.class, (_, method, args) -> switch (method.getName()) {
            case "queryable" -> args[0] == SysUserEntity.class ? queryStub(null, userExists) : queryStub(dbPostList, null);
            case "updatable" -> updateStub(method.getReturnType(), captured);
            case "insertable" -> {
                if (args[0] instanceof List<?> list) {
                    captured.inserted.add(toUserPostList(list));
                }
                yield writeStub(method.getReturnType());
            }
            case "deletable" -> {
                if (args[0] instanceof List<?> list) {
                    captured.deleted.add(toUserPostList(list));
                }
                yield writeStub(method.getReturnType());
            }
            default -> defaultValue(method);
        });
    }

    /**
     * 查询桩：where/select/orderBy/whereById 链式回自身，toList/any 返回预设结果
     *
     * @param toListResult toList 的返回列表（null 视为空）
     * @param anyResult    any 的返回结果（null 视为 false）
     * @return 查询桩
     */
    private static Object queryStub(List<?> toListResult, Boolean anyResult) {
        return Proxy.newProxyInstance(UserServiceChangePostsTest.class.getClassLoader(),
                new Class<?>[]{EntityQueryable.class},
                (p, method, _) -> switch (method.getName()) {
                    case "where", "select", "orderBy", "whereById" -> p;
                    case "toList" -> toListResult == null ? new ArrayList<>() : toListResult;
                    case "any" -> anyResult != null && anyResult;
                    default -> defaultValue(method);
                });
    }

    /**
     * 行级主岗更新桩：记录被更新行的ID（whereById 入参），executeRows 恒 1
     *
     * @param type     写入接口类型（反射取方法返回类型）
     * @param captured 桩捕获容器
     * @return 更新桩
     */
    private static Object updateStub(Class<?> type, Captured captured) {
        return Proxy.newProxyInstance(UserServiceChangePostsTest.class.getClassLoader(),
                new Class<?>[]{type},
                (p, method, args) -> switch (method.getName()) {
                    case "whereById" -> {
                        captured.mainPostUpdateIds.add((Long) args[0]);
                        yield p;
                    }
                    case "where", "batch", "setColumns" -> p;
                    case "executeRows" -> method.getReturnType() == long.class ? 1L : 1;
                    default -> defaultValue(method);
                });
    }

    /**
     * 写入桩（insertable/deletable 的链式层）：where/whereById/batch 回自身，executeRows 返回 1
     *
     * @param type 写入接口类型（反射取方法返回类型）
     * @return 写入桩
     */
    private static Object writeStub(Class<?> type) {
        return Proxy.newProxyInstance(UserServiceChangePostsTest.class.getClassLoader(),
                new Class<?>[]{type},
                (p, method, _) -> switch (method.getName()) {
                    case "where", "whereById", "batch", "setColumns" -> p;
                    case "executeRows" -> method.getReturnType() == long.class ? 1L : 1;
                    default -> defaultValue(method);
                });
    }

    /**
     * 锁服务桩：tryLock 直接同步执行 LockedVoidListener（校验失败异常向调用方传播）
     *
     * @return 锁服务桩
     */
    private static ILockService stubLock() {
        return proxy(ILockService.class, (_, method, args) -> {
            if ("tryLock".equals(method.getName()) && args != null) {
                for (var arg : args) {
                    if (arg instanceof LockedVoidListener listener) {
                        listener.onLocked();
                        break;
                    }
                }
            }
            return defaultValue(method);
        });
    }

    /**
     * 岗位服务桩：getListByIds 按有效岗位ID集合过滤返回实体
     *
     * @param validPostIds 有效岗位ID集合
     * @return 岗位服务桩
     */
    private static IPostService stubPost(Set<Long> validPostIds) {
        return proxy(IPostService.class, (_, method, args) -> {
            if ("getListByIds".equals(method.getName()) && args != null && args[0] instanceof List<?> ids) {
                return ids.stream().filter(id -> validPostIds.contains((Long) id))
                        .map(id -> {
                            var post = new SysPostEntity();
                            post.setId((Long) id);
                            return post;
                        }).toList();
            }
            return defaultValue(method);
        });
    }

    /**
     * 事件总线桩：publish 捕获载荷
     *
     * @param events 捕获列表
     * @return 事件总线桩
     */
    private static IEventBusService stubEventBus(List<Object> events) {
        return proxy(IEventBusService.class, (_, method, args) -> {
            if ("publish".equals(method.getName()) && args != null && args.length == 1) {
                events.add(args[0]);
            }
            return defaultValue(method);
        });
    }

    /**
     * 岗位关联行构造（库中现存行）
     *
     * @param id       行ID
     * @param userId   用户ID
     * @param postId   岗位ID
     * @param mainPost 是否主岗
     * @return 岗位关联行
     */
    private static SysUserPostEntity postRow(long id, long userId, long postId, boolean mainPost) {
        var row = new SysUserPostEntity();
        row.setId(id);
        row.setUserId(userId);
        row.setPostId(postId);
        row.setMainPost(mainPost);
        return row;
    }

    /**
     * 写入批次的行实体提取
     *
     * @param rows 批次原始行
     * @return 用户岗位关联行列表
     */
    private static List<SysUserPostEntity> toUserPostList(List<?> rows) {
        return rows.stream().map(row -> (SysUserPostEntity) row).toList();
    }

    /**
     * 反射注入私有字段（沿父类链查找，db/type 在 BaseService 上）
     *
     * @param target 目标实例
     * @param name   字段名
     * @param value  字段值
     * @throws Exception 字段不存在或注入失败
     */
    private static void setField(Object target, String name, Object value) throws Exception {
        for (var clazz = target.getClass(); clazz != null && clazz != Object.class; clazz = clazz.getSuperclass()) {
            try {
                var field = clazz.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) {
            }
        }
        throw new NoSuchFieldException(name);
    }

    /**
     * 创建接口动态代理
     *
     * @param type    代理接口
     * @param handler 调用处理器
     * @param <T>     接口类型
     * @return 代理实例
     */
    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(UserServiceChangePostsTest.class.getClassLoader(),
                new Class<?>[]{type}, handler);
    }

    /**
     * 未被桩覆盖方法的兜底返回值（基本类型给默认值，其余返回 null）
     *
     * @param method 被调用的方法
     * @return 兜底返回值
     */
    private static Object defaultValue(Method method) {
        var returnType = method.getReturnType();
        if (returnType == boolean.class) {
            return false;
        }
        if (returnType == int.class) {
            return 0;
        }
        if (returnType == long.class) {
            return 0L;
        }
        return null;
    }

    /**
     * 桩捕获容器：写入批次（insertable/deletable）、行级更新ID、发布事件
     */
    private static final class Captured {
        /** insertable 捕获的批次清单 */
        final List<List<SysUserPostEntity>> inserted = new ArrayList<>();
        /** deletable 捕获的批次清单 */
        final List<List<SysUserPostEntity>> deleted = new ArrayList<>();
        /** 行级主岗更新桩捕获的行ID（whereById 入参） */
        final List<Long> mainPostUpdateIds = new ArrayList<>();
        /** eventBus.publish 捕获的事件载荷 */
        final List<Object> events = new ArrayList<>();
    }

    /**
     * 无容器环境下的事务判定替身：按无事务处理，使提交后钩子直接执行
     */
    static class TestUserService extends UserService {
        @Override
        protected boolean inTransaction() {
            return false;
        }
    }
}
