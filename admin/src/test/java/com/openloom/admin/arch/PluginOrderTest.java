package com.openloom.admin.arch;

import org.junit.jupiter.api.Test;
import org.noear.solon.core.Plugin;

import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 插件装配顺序守护。
 * <p>Solon 按 {@code solon.plugin.priority} 降序启动、同值按 classpath 顺序，顺序错了不会启动失败，
 * 而是 {@code @Inject EasyEntityQuery} 等注入器尚未注册、启动后才暴露。本测试把「core 必须严格先于
 * 其它 openLoom 插件」固化为构建期失败；cluster 不在 admin 依赖链上，从 reactor 源码目录补充校验。</p>
 */
class PluginOrderTest {

    private static final String DIR = "META-INF/solon/";
    private static final String PREFIX = "openloom.";
    private static final String CORE = "openloom.core.properties";

    @Test
    void corePluginStartsBeforeAllOtherOpenLoomPlugins() throws Exception {
        Map<String, Properties> onClasspath = loadDeclarations();
        Map<String, Properties> declarations = new TreeMap<>(onClasspath);

        //cluster 不参与 admin 的构建，classpath 上取不到；reactor 内从源码目录补声明，只校验优先级与声明完整性。
        //该类能否加载由 cluster 模块自身编译保证，此处 classpath 无此类，不能做 Class.forName。
        if (!declarations.containsKey("openloom.cluster.properties")) {
            Path cluster = Path.of("..", "cluster", "src", "main", "resources", DIR,
                    "openloom.cluster.properties");
            if (Files.isRegularFile(cluster)) {
                declarations.put("openloom.cluster.properties", load(cluster.toUri().toURL()));
            }
        }

        assertTrue(declarations.keySet().containsAll(
                        Set.of(CORE, "openloom.standalone.properties")),
                "插件声明缺失：" + declarations.keySet());

        Map<String, Integer> priorities = new TreeMap<>();
        for (var entry : declarations.entrySet()) {
            Properties props = entry.getValue();
            String className = props.getProperty("solon.plugin");
            String priority = props.getProperty("solon.plugin.priority");
            assertNotNull(className, entry.getKey() + " 未声明 solon.plugin");
            assertNotNull(priority, entry.getKey() + " 未声明 solon.plugin.priority");
            if (onClasspath.containsKey(entry.getKey())) {
                Class<?> type = Class.forName(className.trim());
                assertTrue(Plugin.class.isAssignableFrom(type),
                        entry.getKey() + " 声明的 " + className + " 未实现 solon Plugin");
            }
            priorities.put(entry.getKey(), Integer.parseInt(priority.trim()));
        }

        int corePriority = priorities.get(CORE);
        for (var entry : priorities.entrySet()) {
            if (CORE.equals(entry.getKey())) {
                continue;
            }
            assertTrue(corePriority > entry.getValue(),
                    "core 必须先于 " + entry.getKey() + " 启动（同值按 classpath 顺序，顺序不保证）：" + priorities);
        }
    }

    private static Map<String, Properties> loadDeclarations() throws Exception {
        Map<String, Properties> result = new TreeMap<>();
        var loader = PluginOrderTest.class.getClassLoader();
        Enumeration<URL> dirs = loader.getResources(DIR);
        while (dirs.hasMoreElements()) {
            URL dir = dirs.nextElement();
            if ("jar".equals(dir.getProtocol())) {
                JarURLConnection conn = (JarURLConnection) dir.openConnection();
                conn.setUseCaches(false);
                try (JarFile jar = conn.getJarFile()) {
                    var entries = jar.entries();
                    while (entries.hasMoreElements()) {
                        JarEntry entry = entries.nextElement();
                        String name = entry.getName();
                        if (!name.startsWith(DIR)) {
                            continue;
                        }
                        String fileName = name.substring(DIR.length());
                        //只看本平台直挂在该目录下的声明，第三方插件（如 org.noear.solon.vault）不受本测试约束
                        if (!fileName.startsWith(PREFIX) || !fileName.endsWith(".properties")
                                || fileName.contains("/")) {
                            continue;
                        }
                        try (InputStream in = jar.getInputStream(entry)) {
                            Properties props = new Properties();
                            props.load(in);
                            result.putIfAbsent(fileName, props);
                        }
                    }
                }
            } else if ("file".equals(dir.getProtocol())) {
                Path path = Path.of(dir.toURI());
                try (Stream<Path> files = Files.list(path)) {
                    for (Path file : files.toList()) {
                        String fileName = file.getFileName().toString();
                        if (fileName.startsWith(PREFIX) && fileName.endsWith(".properties")) {
                            result.putIfAbsent(fileName, load(file.toUri().toURL()));
                        }
                    }
                }
            }
        }
        return result;
    }

    private static Properties load(URL url) throws IOException {
        Properties props = new Properties();
        try (InputStream in = url.openStream()) {
            props.load(in);
        }
        return props;
    }
}
