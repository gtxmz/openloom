package com.openloom.core.service.impl.flow;

import com.openloom.core.domain.flow.SysFlowInstanceEntity;
import com.openloom.core.service.bizDesign.IBizDesignService;
import com.openloom.core.support.UnsafeAllocator;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import com.openloom.core.service.impl.flow.FlowContextSupport;

/**
 * 强制结束的定义缺失降级钉子（FlowContextSupport.resolveDefinitionQuietly）：
 * 版本号缺失、版本行不存在、定义解析失败三种历史脏数据场景一律返回null，
 * 由 forceEnd 以 def=null 的上下文终结实例，保证管理员干预不被阻断。
 */
class FlowForceEndDegradeTest {

    @Test
    void versionMissingDegradesToNull() throws Exception {
        var service = fixture(null);
        assertNull(invokeResolve(service, instance(null)));
    }

    @Test
    void versionRowMissingDegradesToNull() throws Exception {
        var service = fixture(null);
        assertNull(invokeResolve(service, instance(3)));
    }

    @Test
    void malformedDefinitionDegradesToNull() throws Exception {
        var service = fixture("not-a-json");
        assertNull(invokeResolve(service, instance(3)));
    }

    @Test
    void validDefinitionParses() throws Exception {
        var service = fixture("{\"nodes\":[],\"edges\":[]}");
        assertNotNull(invokeResolve(service, instance(3)));
    }

    /**
     * 构造被测服务：绕过构造器并注入设计服务桩
     *
     * @param definitionJson 桩返回的版本定义原文（null=版本行不存在）
     * @return 服务实例
     * @throws Exception 实例分配失败
     */
    private static FlowContextSupport fixture(String definitionJson) throws Exception {
        var service = UnsafeAllocator.allocate(FlowContextSupport.class);
        setField(service, "bizDesignService", designService(definitionJson));
        return service;
    }

    /**
     * 设计服务桩：仅 getVersionDefinition 返回给定定义原文
     *
     * @param definitionJson 版本定义原文
     * @return 接口代理
     */
    private static IBizDesignService designService(String definitionJson) {
        return (IBizDesignService) Proxy.newProxyInstance(IBizDesignService.class.getClassLoader(),
                new Class<?>[]{IBizDesignService.class},
                (proxy, method, args) -> "getVersionDefinition".equals(method.getName()) ? definitionJson : null);
    }

    /**
     * 构造指定版本引用的流程实例
     *
     * @param version 版本号（null=未记录版本）
     * @return 流程实例
     */
    private static SysFlowInstanceEntity instance(Integer version) {
        var instance = new SysFlowInstanceEntity();
        instance.setId(9101L);
        instance.setWorkflowId(77L);
        instance.setWorkflowVersion(version);
        return instance;
    }

    /**
     * 反射调用私有方法 resolveDefinitionQuietly
     *
     * @param service  被测服务
     * @param instance 流程实例
     * @return 解析结果
     * @throws Exception 反射调用失败
     */
    private static Object invokeResolve(FlowContextSupport service, SysFlowInstanceEntity instance) throws Exception {
        var method = FlowContextSupport.class.getDeclaredMethod("resolveDefinitionQuietly", SysFlowInstanceEntity.class);
        method.setAccessible(true);
        return method.invoke(service, instance);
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
