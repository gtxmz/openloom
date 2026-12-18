package com.openloom.core.service.impl.flow;

import com.openloom.common.exception.BusinessException;
import com.openloom.core.domain.flow.definition.FlowNodeProps;
import com.openloom.core.domain.user.SimpleSysUserDTO;
import com.openloom.core.service.user.IUserService;
import com.openloom.core.support.UnsafeAllocator;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.flow.FlowAssigneeResolver;

/**
 * 「由上一节点指定人员」（assigneeType=prev）人员范围强校验（assertWithinScope）的行为钉子。
 *
 * <p>钉住四处边界：</p>
 * <ol>
 * <li>空范围/空预置短路：不查询用户范围（无校验开销、不抛错）；</li>
 * <li>全命中放行：范围业务编码解析为本地ID后交 matchUserScope，全部命中即通过；</li>
 * <li>越界报错：差集非空抛 BusinessException，消息带节点名与越界人「姓名(账号)」，查不到姓名降级为用户ID；</li>
 * <li>单选截断先行：resolvePreset 截断后仅首个参与范围校验（多传的后续即使越界也不报错）。</li>
 * </ol>
 *
 * <p>无容器测试：项目无 Mockito，{@link UnsafeAllocator} 绕过 BaseService 构造器的容器数据源获取
 * （先例 UserServiceChangePostsTest）；userService 走动态 Proxy 桩（仅响应 matchUserScope/getByIds）；
 * assertWithinScope 为私有方法走反射。</p>
 */
class FlowAssigneeScopeTest {

    @Test
    void blankScopeOrPresetShortCircuitsWithoutQuery() throws Exception {
        var stub = new IUserServiceStub();
        var resolver = resolverWith(stub.proxy());
        invokeAssert(resolver, null, List.of(11L), "部门审批");
        invokeAssert(resolver, blankScope(), List.of(11L), "部门审批");
        invokeAssert(resolver, scope(List.of("101"), null, null), List.of(), "部门审批");
        invokeAssert(resolver, scope(List.of("101"), null, null), null, "部门审批");
        assertNull(stub.lastScopeUserIds, "空范围/空预置不查询用户范围");
    }

    @Test
    void allMatchedPassesAndScopeConvertsToLong() throws Exception {
        var stub = new IUserServiceStub();
        stub.matched = List.of(11L, 22L);
        var resolver = resolverWith(stub.proxy());
        invokeAssert(resolver, scope(List.of("101", "102"), List.of("201"), List.of("301")), List.of(11L, 22L), "大额审批");
        assertEquals(List.of(11L, 22L), stub.lastScopeUserIds);
        assertEquals(List.of(101L, 102L), stub.lastRoleIds, "角色编码解析为ID后查询");
        assertEquals(List.of(201L), stub.lastPostIds);
        assertEquals(List.of(301L), stub.lastDeptIds);
    }

    @Test
    void outsideAssigneeThrowsWithNodeNameAndUserName() throws Exception {
        var stub = new IUserServiceStub();
        stub.matched = List.of(11L);
        stub.users = List.of(dto(22L, "张三", "zhangsan"));
        var resolver = resolverWith(stub.proxy());
        var ex = assertThrows(BusinessException.class,
                () -> invokeAssert(resolver, scope(List.of("101"), null, null), List.of(11L, 22L), "总经理审批"));
        assertTrue(ex.getMessage().contains("总经理审批"), "错误信息带节点名");
        assertTrue(ex.getMessage().contains("张三(zhangsan)"), "错误信息带越界人姓名(账号)");
    }

    @Test
    void outsideUserWithoutNameFallsBackToId() throws Exception {
        var stub = new IUserServiceStub();
        stub.matched = List.of();
        stub.users = List.of();
        var resolver = resolverWith(stub.proxy());
        var ex = assertThrows(BusinessException.class,
                () -> invokeAssert(resolver, scope(null, List.of("201"), null), List.of(99L), "部门审批"));
        assertTrue(ex.getMessage().contains("用户ID[99]"), "查不到姓名降级为用户ID");
    }

    @Test
    @SuppressWarnings("unchecked")
    void singleSelectTruncationChecksOnlyFirst() throws Exception {
        //resolvePreset 截断后仅首个参与范围校验：多传的第二个即使越界也不报错
        var stub = new IUserServiceStub();
        stub.matched = List.of(11L);
        var resolver = resolverWith(stub.proxy());
        var preset = FlowAssigneeResolver.class.getDeclaredMethod("resolvePreset", FlowNodeProps.Manual.class, List.class);
        preset.setAccessible(true);
        var truncated = (List<Long>) preset.invoke(resolver, new FlowNodeProps.Manual(), List.of(11L, 22L));
        invokeAssert(resolver, scope(List.of("101"), null, null), truncated, "部门审批");
        assertEquals(List.of(11L), stub.lastScopeUserIds, "仅首个参与校验");
    }

    /**
     * 反射调用私有方法 assertWithinScope（解包 InvocationTargetException，业务异常直抛）
     *
     * @param resolver 解析器（userService 已注入桩）
     * @param scope    人员范围配置（可为null）
     * @param userIds  预指定用户ID列表（可为null/空）
     * @param nodeName 人工节点名称
     * @throws Exception 反射调用失败或目标方法业务异常
     */
    private static void invokeAssert(FlowAssigneeResolver resolver, FlowNodeProps.PrevAssigneeScope scope,
                                     List<Long> userIds, String nodeName) throws Exception {
        var method = FlowAssigneeResolver.class.getDeclaredMethod("assertWithinScope",
                FlowNodeProps.PrevAssigneeScope.class, List.class, String.class);
        method.setAccessible(true);
        try {
            method.invoke(resolver, scope, userIds, nodeName);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Exception cause) {
                throw cause;
            }
            throw e;
        }
    }

    /**
     * 构造解析器实例并注入桩 userService
     *
     * @param userService 桩服务
     * @return 解析器
     * @throws Exception 反射注入失败
     */
    private static FlowAssigneeResolver resolverWith(IUserService userService) throws Exception {
        var resolver = UnsafeAllocator.allocate(FlowAssigneeResolver.class);
        var field = FlowAssigneeResolver.class.getDeclaredField("userService");
        field.setAccessible(true);
        field.set(resolver, userService);
        var orgField = FlowAssigneeResolver.class.getDeclaredField("orgRefResolver");
        orgField.setAccessible(true);
        orgField.set(resolver, orgRefResolver());
        return resolver;
    }

    /**
     * 构造组织引用解析器（纯数字编码按原值转ID，便于断言；角色/岗位/部门服务走动态代理桩）
     *
     * @return 解析器
     * @throws Exception 反射注入失败
     */
    @SuppressWarnings("unchecked")
    private static FlowOrgRefResolver orgRefResolver() throws Exception {
        var resolver = UnsafeAllocator.allocate(FlowOrgRefResolver.class);
        var perm = (com.openloom.core.service.perm.IPermService) Proxy.newProxyInstance(
                com.openloom.core.service.perm.IPermService.class.getClassLoader(),
                new Class<?>[]{com.openloom.core.service.perm.IPermService.class},
                (proxyObj, method, args) -> switch (method.getName()) {
                    case "getRoleIdsByCodes" -> ((List<String>) args[0]).stream().map(Long::valueOf).toList();
                    case "toString" -> "IPermServiceStub";
                    case "hashCode" -> System.identityHashCode(proxyObj);
                    case "equals" -> proxyObj == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        var post = (com.openloom.core.service.post.IPostService) Proxy.newProxyInstance(
                com.openloom.core.service.post.IPostService.class.getClassLoader(),
                new Class<?>[]{com.openloom.core.service.post.IPostService.class},
                (proxyObj, method, args) -> switch (method.getName()) {
                    case "getListByCodes" -> ((List<String>) args[0]).stream().map(code -> {
                        var entity = new com.openloom.core.domain.post.SysPostEntity();
                        entity.setId(Long.valueOf(code));
                        entity.setCode(code);
                        return entity;
                    }).toList();
                    case "toString" -> "IPostServiceStub";
                    case "hashCode" -> System.identityHashCode(proxyObj);
                    case "equals" -> proxyObj == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        var dept = (com.openloom.core.service.dept.IDeptService) Proxy.newProxyInstance(
                com.openloom.core.service.dept.IDeptService.class.getClassLoader(),
                new Class<?>[]{com.openloom.core.service.dept.IDeptService.class},
                (proxyObj, method, args) -> switch (method.getName()) {
                    case "getListByCodes" -> ((List<String>) args[0]).stream().map(code -> {
                        var dto = new com.openloom.core.domain.dept.SysDeptDTO();
                        dto.setId(Long.valueOf(code));
                        dto.setCode(code);
                        return dto;
                    }).toList();
                    case "toString" -> "IDeptServiceStub";
                    case "hashCode" -> System.identityHashCode(proxyObj);
                    case "equals" -> proxyObj == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
        setField(resolver, "permService", perm);
        setField(resolver, "postService", post);
        setField(resolver, "deptService", dept);
        return resolver;
    }

    /**
     * 反射注入字段
     *
     * @param target 目标对象
     * @param name   字段名
     * @param value  字段值
     * @throws Exception 反射失败
     */
    private static void setField(Object target, String name, Object value) throws Exception {
        var field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    /**
     * 构造人员范围
     *
     * @param roleCodes 角色编码列表
     * @param postCodes 岗位编码列表
     * @param deptCodes 部门编码列表
     * @return 范围对象
     */
    private static FlowNodeProps.PrevAssigneeScope scope(List<String> roleCodes, List<String> postCodes, List<String> deptCodes) {
        var scope = new FlowNodeProps.PrevAssigneeScope();
        scope.setRoleCodes(roleCodes);
        scope.setPostCodes(postCodes);
        scope.setDeptCodes(deptCodes);
        return scope;
    }

    /**
     * 构造三组全空范围
     *
     * @return 全空范围对象
     */
    private static FlowNodeProps.PrevAssigneeScope blankScope() {
        return scope(List.of(), List.of(), List.of());
    }

    /**
     * 构造用户简单信息
     *
     * @param id      用户ID
     * @param name    姓名
     * @param account 账号
     * @return 用户信息
     */
    private static SimpleSysUserDTO dto(Long id, String name, String account) {
        var dto = new SimpleSysUserDTO();
        dto.setId(id);
        dto.setName(name);
        dto.setAccount(account);
        return dto;
    }

    /**
     * IUserService 动态代理桩：matchUserScope 记录入参并返回预置命中集，getByIds 返回预置用户
     */
    private static final class IUserServiceStub {
        /** 最近一次 matchUserScope 的 userIds 入参（未调用为null） */
        private List<Long> lastScopeUserIds;
        /** 最近一次 matchUserScope 的 roleIds 入参 */
        private List<Long> lastRoleIds;
        /** 最近一次 matchUserScope 的 postIds 入参 */
        private List<Long> lastPostIds;
        /** 最近一次 matchUserScope 的 deptIds 入参 */
        private List<Long> lastDeptIds;
        /** 预置命中用户ID集合 */
        private List<Long> matched = List.of();
        /** 预置 getByIds 返回的用户 */
        private List<SimpleSysUserDTO> users = List.of();

        /**
         * 创建桩代理
         *
         * @return IUserService 代理
         */
        @SuppressWarnings("unchecked")
        private IUserService proxy() {
            return (IUserService) Proxy.newProxyInstance(IUserService.class.getClassLoader(),
                    new Class<?>[]{IUserService.class}, (proxyObj, method, args) -> switch (method.getName()) {
                        case "matchUserScope" -> {
                            lastScopeUserIds = (List<Long>) args[0];
                            lastRoleIds = (List<Long>) args[1];
                            lastPostIds = (List<Long>) args[2];
                            lastDeptIds = (List<Long>) args[3];
                            yield matched;
                        }
                        case "getByIds" -> users;
                        case "toString" -> "IUserServiceStub";
                        case "hashCode" -> System.identityHashCode(proxyObj);
                        case "equals" -> proxyObj == args[0];
                        default -> throw new UnsupportedOperationException(method.getName());
                    });
        }
    }
}
