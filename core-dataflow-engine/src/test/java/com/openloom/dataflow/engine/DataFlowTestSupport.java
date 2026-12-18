package com.openloom.dataflow.engine;

import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.NodeRegistry;

import java.lang.reflect.Field;
import java.util.Map;

/**
 * 数据流引擎测试支撑：不启动容器构造节点注册表，并反射注入被测对象的内置依赖。
 *
 * @since 0.0.1
 */
final class DataFlowTestSupport {

    private DataFlowTestSupport() {
    }

    /**
     * 构造含指定节点实现的注册表
     *
     * @param handlers 节点实现
     * @return 注册表
     */
    static NodeRegistry registry(NodeHandler... handlers) {
        var registry = new NodeRegistry();
        Map<String, NodeHandler> map = field(registry, "handlers");
        for (NodeHandler handler : handlers) {
            map.put(handler.type(), handler);
        }
        return registry;
    }

    /**
     * 注入私有依赖字段
     *
     * @param target    被测对象
     * @param fieldName 字段名
     * @param value     字段值
     */
    static void inject(Object target, String fieldName, Object value) {
        try {
            Field field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T field(Object target, String fieldName) {
        try {
            Field field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            return (T) field.get(target);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
