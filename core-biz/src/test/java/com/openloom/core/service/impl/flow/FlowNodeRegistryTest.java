package com.openloom.core.service.impl.flow;

import com.openloom.common.exception.ArgumentException;
import com.openloom.core.domain.flow.FlowConst;
import com.openloom.core.domain.flow.definition.FlowNode;
import com.openloom.core.domain.flow.definition.FlowRefScanner;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 节点注册表测试：钉住「新增一种节点只需新增一个类」的扩展契约与启动期 fail-fast 校验。
 */
class FlowNodeRegistryTest {

    /**
     * 业务扩展节点样例：不做任何事，只沿首边推进
     */
    private static final class BizDemoNodeHandler implements FlowNodeHandler {
        @Override
        public String type() {
            return "biz:test:noop";
        }

        @Override
        public String displayName() {
            return "测试扩展节点";
        }

        @Override
        public String group() {
            return "业务扩展";
        }

        @Override
        public void advance(FlowNodeContext ctx) {
            ctx.moveAlongFirstEdge();
        }
    }

    private static FlowNodeRegistry registryOf(FlowNodeHandler... extras) {
        var beans = new ArrayList<FlowNodeHandler>(FlowNodeRegistry.builtinHandlers());
        beans.addAll(List.of(extras));
        var registry = new FlowNodeRegistry();
        registry.registerAll(beans);
        return registry;
    }

    @Test
    void builtinRegistryCoversAllTwelveNodeTypes() {
        var registry = FlowNodeRegistry.builtinOnly();
        assertEquals(12, registry.handlers().size(), "内置 12 种节点必须全部注册");
        assertEquals(12, registry.metas().size());
        for (var type : List.of(FlowConst.TYPE_START, FlowConst.TYPE_END, FlowConst.TYPE_VOID, FlowConst.TYPE_MANUAL,
                FlowConst.TYPE_CONDITION, FlowConst.TYPE_PARALLEL, FlowConst.TYPE_MERGE, FlowConst.TYPE_CC,
                FlowConst.TYPE_SUBPROCESS, FlowConst.TYPE_TASK, FlowConst.TYPE_WAIT_EVENT, FlowConst.TYPE_ANNOTATION)) {
            assertTrue(registry.contains(type), "缺内置节点: " + type);
        }
    }

    @Test
    void bizExtensionIsAddedByOneClassAndAppearsInMetas() {
        var registry = registryOf(new BizDemoNodeHandler());
        var meta = registry.metas().stream().filter(m -> "biz:test:noop".equals(m.type())).findFirst().orElse(null);
        assertNotNull(meta, "新增一个 biz: 实现类后元数据接口应自动返回该节点");
        assertEquals("biz", meta.origin());
        assertEquals("测试扩展节点", meta.displayName());
        assertTrue(registry.metas().size() > 12, "业务扩展不挤占内置节点");
    }

    @Test
    void duplicateTypeFailsFast() {
        var duplicate = new BizDemoNodeHandler();
        assertThrows(IllegalStateException.class, () -> registryOf(duplicate, new BizDemoNodeHandler()));
    }

    @Test
    void extensionWithoutBizPrefixFailsFast() {
        var illegal = new FlowNodeHandler() {
            @Override
            public String type() {
                return "custom_node";
            }

            @Override
            public String displayName() {
                return "非法前缀";
            }

            @Override
            public String group() {
                return "业务扩展";
            }

            @Override
            public void advance(FlowNodeContext ctx) {
            }
        };
        assertThrows(IllegalStateException.class, () -> registryOf(illegal));
    }

    @Test
    void missingBuiltinTypeFailsFast() {
        var registry = new FlowNodeRegistry();
        var beans = new ArrayList<FlowNodeHandler>(FlowNodeRegistry.builtinHandlers());
        beans.removeIf(handler -> FlowConst.TYPE_MERGE.equals(handler.type()));
        assertThrows(IllegalStateException.class, () -> registry.registerAll(beans));
    }

    @Test
    void unknownTypeIsRejectedByGetButToleratedByFind() {
        var registry = FlowNodeRegistry.builtinOnly();
        assertThrows(ArgumentException.class, () -> registry.get("not_exists"));
        assertNull(registry.find("not_exists"), "只读扫描场景用 find 容忍未知类型");
    }

    @Test
    void registryHandlersServeAsRefProviders() {
        var registry = FlowNodeRegistry.builtinOnly();
        var node = new FlowNode();
        node.setId("n1");
        node.setType(FlowConst.TYPE_START);
        var properties = new java.util.LinkedHashMap<String, Object>();
        properties.put("formFields", List.of("amount"));
        node.setProperties(properties);
        var hits = registry.handlers().get(FlowConst.TYPE_START).refs(node);
        assertNotNull(hits);
        assertEquals(1, hits.size());
        assertEquals(FlowRefScanner.RefSource.FORM_FIELD, hits.getFirst().source());
        assertEquals("amount", hits.getFirst().value());
    }
}
