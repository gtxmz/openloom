package com.openloom.core.service.impl.dydatasource;

import com.openloom.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import javax.tools.JavaCompiler;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 驱动 JAR 解析器测试：现场编译假 Driver 类打包后解析，覆盖 services 优先、全类扫描与空包拒绝。
 */
class DriverJarScannerTest {

    private static final String FAKE_DRIVER = """
            package fake;
            import java.sql.*;
            import java.util.Properties;
            import java.util.logging.Logger;
            public class FakeDriver implements Driver {
                public Connection connect(String url, Properties info) { return null; }
                public boolean acceptsURL(String url) { return url != null && url.startsWith("jdbc:fake:"); }
                public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) { return new DriverPropertyInfo[0]; }
                public int getMajorVersion() { return 1; }
                public int getMinorVersion() { return 0; }
                public boolean jdbcCompliant() { return false; }
                public Logger getParentLogger() throws SQLFeatureNotSupportedException { throw new SQLFeatureNotSupportedException(); }
            }
            """;

    @Test
    void findsDriverWithoutServicesFile() throws IOException {
        byte[] jar = buildJar(Map.of("fake.FakeDriver", FAKE_DRIVER), null, "8.0.33");

        var result = DriverJarScanner.scan(List.of(jar));

        assertEquals(List.of("fake.FakeDriver"), result.classNames());
        assertEquals("fake.FakeDriver", result.defaultClass());
        assertEquals("8.0.33", result.version());
    }

    @Test
    void servicesDeclarationWinsAsDefault() throws IOException {
        String alpha = FAKE_DRIVER.replace("class FakeDriver", "class AlphaDriver");
        String beta = FAKE_DRIVER.replace("class FakeDriver", "class BetaDriver");
        byte[] jar = buildJar(Map.of("fake.AlphaDriver", alpha, "fake.BetaDriver", beta),
                "fake.BetaDriver\n", null);

        var result = DriverJarScanner.scan(List.of(jar));

        assertEquals(2, result.classNames().size());
        assertEquals("fake.BetaDriver", result.defaultClass());
    }

    @Test
    void ignoresNonDriverClasses() throws IOException {
        String helper = "package fake; public class Helper { public static int one() { return 1; } }";
        byte[] jar = buildJar(Map.of("fake.FakeDriver", FAKE_DRIVER, "fake.Helper", helper), null, null);

        var result = DriverJarScanner.scan(List.of(jar));

        assertEquals(List.of("fake.FakeDriver"), result.classNames());
    }

    @Test
    void rejectsJarWithoutDriver() throws IOException {
        String helper = "package fake; public class Helper { }";
        byte[] jar = buildJar(Map.of("fake.Helper", helper), null, null);

        assertThrows(BusinessException.class, () -> DriverJarScanner.scan(List.of(jar)));
    }

    /**
     * 现场编译源码并打包为 JAR 字节
     *
     * @param sources 类名 → 源码
     * @param services META-INF/services/java.sql.Driver 内容（可为 null）
     * @param version  MANIFEST Implementation-Version（可为 null）
     * @return JAR 字节
     */
    static byte[] buildJar(Map<String, String> sources, String services, String version) throws IOException {
        Path src = Files.createTempDirectory("driver-src");
        Path out = Files.createTempDirectory("driver-out");
        List<Path> files = new ArrayList<>();
        for (var entry : sources.entrySet()) {
            Path file = src.resolve(entry.getKey().replace('.', '/') + ".java");
            Files.createDirectories(file.getParent());
            Files.writeString(file, entry.getValue());
            files.add(file);
        }

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertTrue(compiler != null, "当前 JDK 未提供 JavaCompiler");
        try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            var units = fileManager.getJavaFileObjectsFromPaths(files);
            boolean ok = compiler.getTask(null, fileManager, null, List.of("-d", out.toString()), null, units).call();
            assertTrue(ok, "测试源码编译失败");
        }

        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        if (version != null) {
            manifest.getMainAttributes().putValue("Implementation-Version", version);
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (JarOutputStream jos = new JarOutputStream(bos, manifest);
             var stream = Files.walk(out)) {
            for (Path path : stream.filter(Files::isRegularFile).toList()) {
                String name = out.relativize(path).toString().replace('\\', '/');
                jos.putNextEntry(new JarEntry(name));
                jos.write(Files.readAllBytes(path));
                jos.closeEntry();
            }
            if (services != null) {
                jos.putNextEntry(new JarEntry("META-INF/services/java.sql.Driver"));
                jos.write(services.getBytes(StandardCharsets.UTF_8));
                jos.closeEntry();
            }
        }
        return bos.toByteArray();
    }
}
