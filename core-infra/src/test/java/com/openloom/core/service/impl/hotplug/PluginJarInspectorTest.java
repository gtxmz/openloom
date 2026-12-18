package com.openloom.core.service.impl.hotplug;

import com.openloom.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 插件 jar 校验测试：正常包解析与缺入口声明、宿主类、非法版本等拒绝场景。
 */
class PluginJarInspectorTest {

    private static final String SOLON_ENTRY = "META-INF/solon/demo.properties";
    private static final String INFO_ENTRY = "plugin-info.properties";

    @Test
    void inspectNormalJar() throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put(SOLON_ENTRY, "solon.plugin=demo.DemoPlugin\n");
        entries.put(INFO_ENTRY, """
                plugin.id=demo-plugin
                plugin.name=演示插件
                plugin.version=1.0.0
                plugin.author=openloom
                plugin.description=演示插件
                """);
        entries.put("demo/DemoPlugin.class", "fake");

        byte[] bytes = jar(entries);
        PluginJarInspector.JarInfo info = PluginJarInspector.inspect(bytes);

        assertEquals("demo-plugin", info.pluginId());
        assertEquals("演示插件", info.name());
        assertEquals("1.0.0", info.version());
        assertEquals("openloom", info.author());
        assertEquals("demo.DemoPlugin", info.pluginClasses());
        assertEquals(bytes.length, info.size());
        assertNotNull(info.sha256());
        assertEquals(64, info.sha256().length());
    }

    @Test
    void multiPluginClassesAreJoined() throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put(SOLON_ENTRY, "solon.plugin=a.Plugin, b.Plugin\n");
        entries.put(INFO_ENTRY, minimalInfo("1.0.0"));

        assertEquals("a.Plugin,b.Plugin", PluginJarInspector.inspect(jar(entries)).pluginClasses());
    }

    @Test
    void rejectWithoutSolonPlugin() throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put("META-INF/solon/demo.properties", "solon.plugin=\n");
        entries.put(INFO_ENTRY, minimalInfo("1.0.0"));

        assertThrows(BusinessException.class, () -> PluginJarInspector.inspect(jar(entries)));
    }

    @Test
    void rejectWithoutPluginInfo() throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put(SOLON_ENTRY, "solon.plugin=demo.DemoPlugin\n");

        assertThrows(BusinessException.class, () -> PluginJarInspector.inspect(jar(entries)));
    }

    @Test
    void rejectHostClasses() throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put(SOLON_ENTRY, "solon.plugin=demo.DemoPlugin\n");
        entries.put(INFO_ENTRY, minimalInfo("1.0.0"));
        entries.put("com/openloom/core/kernel/base/Entity.class", "fake");

        assertThrows(BusinessException.class, () -> PluginJarInspector.inspect(jar(entries)));
    }

    @Test
    void rejectIllegalVersion() throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put(SOLON_ENTRY, "solon.plugin=demo.DemoPlugin\n");
        entries.put(INFO_ENTRY, minimalInfo("1.0"));

        assertThrows(BusinessException.class, () -> PluginJarInspector.inspect(jar(entries)));
    }

    @Test
    void rejectIllegalPluginId() throws IOException {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put(SOLON_ENTRY, "solon.plugin=demo.DemoPlugin\n");
        entries.put(INFO_ENTRY, """
                plugin.id=Demo_Plugin
                plugin.name=演示
                plugin.version=1.0.0
                """);

        assertThrows(BusinessException.class, () -> PluginJarInspector.inspect(jar(entries)));
    }

    @Test
    void rejectEmptyBytes() {
        assertThrows(BusinessException.class, () -> PluginJarInspector.inspect(new byte[0]));
        assertThrows(BusinessException.class, () -> PluginJarInspector.inspect(null));
    }

    private static String minimalInfo(String version) {
        return """
                plugin.id=demo-plugin
                plugin.name=演示插件
                plugin.version=%s
                """.formatted(version);
    }

    private static byte[] jar(Map<String, String> entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(out)) {
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(entry.getKey()));
                zos.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
        return out.toByteArray();
    }
}
