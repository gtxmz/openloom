package com.openloom.core.controller.plugin;

import org.junit.jupiter.api.Test;
import org.noear.solon.annotation.Mapping;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 插件管理控制面路径钉子（L4/M3）：全部接口挂在 /master/ 前缀下，
 * 集群模式下由 LeaderForwardFilter 透明转发到主节点执行。
 */
class PluginMasterPathTest {

    @Test
    void pluginControllerMappingIsUnderMasterPrefix() {
        Mapping mapping = PluginController.class.getAnnotation(Mapping.class);
        assertNotNull(mapping, "PluginController 必须声明类级 Mapping");
        assertTrue(mapping.value().startsWith("/master/plugin"),
                "插件管理接口需位于 /master/ 前缀下：" + mapping.value());
    }
}
