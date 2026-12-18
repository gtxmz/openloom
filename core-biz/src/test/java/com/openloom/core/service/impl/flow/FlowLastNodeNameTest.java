package com.openloom.core.service.impl.flow;

import com.easy.query.api.proxy.client.EasyEntityQuery;
import com.easy.query.api.proxy.entity.select.EntityQueryable;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.SysFlowNodeInstanceEntity;
import com.openloom.core.support.UnsafeAllocator;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import com.openloom.core.service.impl.flow.FlowNotifyService;

/**
 * 终态最后到达节点名解析钉子（FlowNotifyService.resolveLastArrivedNodeName）：
 * 终态不再清空实例当前节点列，正常通过=结束节点、人工作废=作废节点、强制结束/异常终止=终止时最后一条节点记录；
 * 实例无节点记录时回退原当前节点名，仍为空返回空串，超长按实例列长度截断。
 *
 * <p>无容器测试：项目无 Mockito，{@link UnsafeAllocator} 绕过 BaseService 构造器的容器数据源获取
 * （先例 FlowForceEndDegradeTest / FlowRecordPageTest）；resolveLastArrivedNodeName 为私有方法走反射调用，
 * db（easy-query）用动态代理桩，firstOrNull 直接返回 SQL「按ID倒序」后的首条节点记录。</p>
 */
class FlowLastNodeNameTest {

    @Test
    void approvedTakesEndNodeName() throws Exception {
        var service = fixture(List.of(node(20, "结束")));
        assertEquals("结束", invokeResolve(service, 9001L, "财务审批"), "正常通过显示结束节点名");
    }

    @Test
    void voidedTakesVoidNodeName() throws Exception {
        var service = fixture(List.of(node(22, "作废")));
        assertEquals("作废", invokeResolve(service, 9001L, "财务审批"), "人工作废显示作废节点名");
    }

    @Test
    void forceFinishedTakesStayingNodeName() throws Exception {
        var service = fixture(List.of(node(18, "财务审批")));
        assertEquals("财务审批", invokeResolve(service, 9001L, "部门审批"), "强制结束显示终止时停留节点名");
    }

    @Test
    void parallelFinishTakesLatestInsertedNode() throws Exception {
        //桩入参即 SQL 按ID倒序结果：并行分支同时结束取最后插入者（id 大者）
        var service = fixture(List.of(node(31, "结束"), node(30, "结束")));
        assertEquals("结束", invokeResolve(service, 9001L, null));
    }

    @Test
    void noNodeRecordFallsBackToCurrentNodeNames() throws Exception {
        var service = fixture(List.of());
        assertEquals("部门审批", invokeResolve(service, 9001L, "部门审批"), "无节点记录回退原当前节点名");
    }

    @Test
    void noNodeRecordAndNoFallbackReturnsEmpty() throws Exception {
        var service = fixture(List.of());
        assertEquals("", invokeResolve(service, 9001L, null), "无节点记录且原值为空返回空串");
    }

    @Test
    void nullNodeNameFallsBackToEmpty() throws Exception {
        var service = fixture(List.of(node(40, null)));
        assertEquals("", invokeResolve(service, 9001L, "部门审批"), "节点名快照为空返回空串");
    }

    @Test
    void overlongNodeNameTruncatedToColumnLength() throws Exception {
        var longName = "节".repeat(600);
        var service = fixture(List.of(node(50, longName)));
        var resolved = invokeResolve(service, 9001L, null);
        assertEquals(500, resolved.length(), "按实例当前节点列长度500截断");
        assertEquals(longName.substring(0, 500), resolved);
    }

    /**
     * 构造被测服务：绕过构造器并注入数据源桩
     *
     * @param orderedNodes 节点执行记录（按ID倒序，首条即最后到达节点）
     * @return 服务实例
     * @throws Exception 实例分配失败
     */
    private static FlowNotifyService fixture(List<SysFlowNodeInstanceEntity> orderedNodes) throws Exception {
        var service = UnsafeAllocator.allocate(FlowNotifyService.class);
        setField(service, "db", stubDb(orderedNodes));
        return service;
    }

    /**
     * 数据源桩：queryable 返回节点记录查询桩，其余方法返回默认值
     *
     * @param orderedNodes 节点执行记录（按ID倒序）
     * @return 数据源桩
     */
    private static EasyEntityQuery stubDb(List<SysFlowNodeInstanceEntity> orderedNodes) {
        return (EasyEntityQuery) Proxy.newProxyInstance(FlowLastNodeNameTest.class.getClassLoader(),
                new Class<?>[]{EasyEntityQuery.class},
                (proxy, method, args) -> "queryable".equals(method.getName())
                        ? nodeQueryStub(orderedNodes) : defaultValue(method));
    }

    /**
     * 节点记录查询桩：where/orderBy 链式回自身，firstOrNull 返回预置首条
     *
     * @param orderedNodes 节点执行记录（按ID倒序）
     * @return 查询桩
     */
    private static Object nodeQueryStub(List<SysFlowNodeInstanceEntity> orderedNodes) {
        return Proxy.newProxyInstance(FlowLastNodeNameTest.class.getClassLoader(),
                new Class<?>[]{EntityQueryable.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "where", "orderBy" -> proxy;
                    case "firstOrNull" -> orderedNodes.isEmpty() ? null : orderedNodes.get(0);
                    default -> defaultValue(method);
                });
    }

    /**
     * 反射调用私有方法 resolveLastArrivedNodeName
     *
     * @param service    被测服务
     * @param instanceId 流程实例ID
     * @param fallback   无节点记录时的回退值
     * @return 最后到达节点名
     * @throws Exception 反射调用失败
     */
    private static String invokeResolve(FlowNotifyService service, Long instanceId, String fallback) throws Exception {
        var method = FlowNotifyService.class.getDeclaredMethod("resolveLastArrivedNodeName", Long.class, String.class);
        method.setAccessible(true);
        return (String) method.invoke(service, instanceId, fallback);
    }

    /**
     * 节点执行记录构造
     *
     * @param id       记录ID（越大越新）
     * @param nodeName 节点名快照
     * @return 节点执行记录
     */
    private static SysFlowNodeInstanceEntity node(long id, String nodeName) {
        var node = new SysFlowNodeInstanceEntity();
        node.setId(id);
        node.setNodeName(nodeName);
        node.setState(FlowConst.NODE_COMPLETED);
        return node;
    }

    /**
     * 反射注入私有字段（沿父类链查找，db 在 BaseService 上）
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
}
