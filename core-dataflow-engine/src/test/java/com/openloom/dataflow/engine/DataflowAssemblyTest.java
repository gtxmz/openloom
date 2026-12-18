package com.openloom.dataflow.engine;

import com.openloom.dataflow.engine.node.NodeHandler;
import com.openloom.dataflow.engine.node.NodeRegistry;
import org.junit.jupiter.api.Test;
import org.noear.solon.core.AppContext;

import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 数据流引擎装配冒烟：core 通过独立模块扫描 {@code com.openloom.dataflow}，节点与注册表必须可装配。
 */
class DataflowAssemblyTest {

    @Test
    void scansAndRegistersEngineNodesFromClasspath() {
        AppContext context = new AppContext();
        context.beanScan("com.openloom.dataflow");
        var handlers = new ArrayList<>(context.getBeansOfType(NodeHandler.class));
        //core-dataflow-engine 内 19 个节点（含条件分支的 EdgeRouter）；core 保留的 6 个业务节点不在本扫描根内
        assertEquals(19, handlers.size(), "迁出节点装配数");
        assertNotNull(context.getBean(NodeRegistry.class), "NodeRegistry 未装配");
        //collect 会执行类型唯一性与 builtin: 前缀校验，装配不完整时直接失败
        new NodeRegistry().collect(context);
    }
}
