package com.openloom.core.service.impl.flow;

import com.openloom.core.domain.bizDesign.SysBizWorkflowEntity;
import com.openloom.core.domain.flow.SysFlowInstanceEntity;
import com.openloom.core.service.bizDesign.IBizDesignService;
import com.openloom.core.support.UnsafeAllocator;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.flow.FlowNotifyService;

/**
 * 流程结束消息开关钉子（FlowNotifyService.finishNotifyEnabled）：
 * 工作流ID缺失、工作流不存在、配置为空或为false时均按不发送处理，仅开关为true时发送。
 */
class FlowFinishNotifySwitchTest {

    @Test
    void workflowIdMissingDisablesNotify() throws Exception {
        var service = fixture(null);
        assertFalse(invokeEnabled(service, instance(null)));
    }

    @Test
    void workflowMissingDisablesNotify() throws Exception {
        var service = fixture(null);
        assertFalse(invokeEnabled(service, instance(77L)));
    }

    @Test
    void nullFlagDisablesNotify() throws Exception {
        var service = fixture(workflow(null));
        assertFalse(invokeEnabled(service, instance(77L)));
    }

    @Test
    void falseFlagDisablesNotify() throws Exception {
        var service = fixture(workflow(false));
        assertFalse(invokeEnabled(service, instance(77L)));
    }

    @Test
    void trueFlagEnablesNotify() throws Exception {
        var service = fixture(workflow(true));
        assertTrue(invokeEnabled(service, instance(77L)));
    }

    /**
     * 构造被测服务：绕过构造器并注入设计服务桩
     *
     * @param workflow 桩返回的工作流（null=工作流不存在）
     * @return 服务实例
     * @throws Exception 实例分配失败
     */
    private static FlowNotifyService fixture(SysBizWorkflowEntity workflow) throws Exception {
        var service = UnsafeAllocator.allocate(FlowNotifyService.class);
        setField(service, "bizDesignService", designService(workflow));
        return service;
    }

    /**
     * 设计服务桩：仅 getWorkflowById 返回给定工作流
     *
     * @param workflow 工作流
     * @return 接口代理
     */
    private static IBizDesignService designService(SysBizWorkflowEntity workflow) {
        return (IBizDesignService) Proxy.newProxyInstance(IBizDesignService.class.getClassLoader(),
                new Class<?>[]{IBizDesignService.class},
                (proxy, method, args) -> "getWorkflowById".equals(method.getName()) ? workflow : null);
    }

    /**
     * 构造指定工作流引用的流程实例
     *
     * @param workflowId 工作流ID（null=未记录）
     * @return 流程实例
     */
    private static SysFlowInstanceEntity instance(Long workflowId) {
        var instance = new SysFlowInstanceEntity();
        instance.setId(9201L);
        instance.setWorkflowId(workflowId);
        return instance;
    }

    /**
     * 构造指定开关值的工作流
     *
     * @param enabled 结束消息开关值
     * @return 工作流
     */
    private static SysBizWorkflowEntity workflow(Boolean enabled) {
        var workflow = new SysBizWorkflowEntity();
        workflow.setId(77L);
        workflow.setFinishNotifyEnabled(enabled);
        return workflow;
    }

    /**
     * 反射调用私有方法 finishNotifyEnabled
     *
     * @param service  被测服务
     * @param instance 流程实例
     * @return 是否发送结束提醒
     * @throws Exception 反射调用失败
     */
    private static boolean invokeEnabled(FlowNotifyService service, SysFlowInstanceEntity instance) throws Exception {
        var method = FlowNotifyService.class.getDeclaredMethod("finishNotifyEnabled", SysFlowInstanceEntity.class);
        method.setAccessible(true);
        return (boolean) method.invoke(service, instance);
    }

    /**
     * 反射向目标对象字段赋值（沿继承链查找）
     *
     * @param target 目标对象
     * @param name   字段名
     * @param value  字段值
     * @throws Exception 赋值失败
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
}
