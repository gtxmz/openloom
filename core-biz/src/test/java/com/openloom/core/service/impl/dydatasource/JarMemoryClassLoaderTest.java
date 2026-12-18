package com.openloom.core.service.impl.dydatasource;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 内存类加载器测试：主包优先（同名类）、资源读取与关闭后释放。
 */
class JarMemoryClassLoaderTest {

    @Test
    void firstJarWinsForDuplicateClass() throws Exception {
        byte[] first = DriverJarScannerTest.buildJar(Map.of("dup.Marker",
                "package dup; public class Marker { public static String v() { return \"one\"; } }"), null, null);
        byte[] second = DriverJarScannerTest.buildJar(Map.of("dup.Marker",
                "package dup; public class Marker { public static String v() { return \"two\"; } }"), null, null);

        try (var classLoader = new JarMemoryClassLoader("test", List.of(first, second),
                getClass().getClassLoader())) {
            Class<?> marker = classLoader.loadClass("dup.Marker");
            assertEquals("one", marker.getMethod("v").invoke(null));
        }
    }

    @Test
    void readsResourcesFromJar() throws Exception {
        byte[] jar = resourceJar("conf/driver.properties", "a=1");
        try (var classLoader = new JarMemoryClassLoader("test", List.of(jar), getClass().getClassLoader())) {
            assertNotNull(classLoader.getResource("conf/driver.properties"));
            assertEquals("a=1", read(classLoader.getResourceAsStream("conf/driver.properties")));
        }
    }

    @Test
    void closeReleasesEntries() throws Exception {
        byte[] jar = resourceJar("conf/driver.properties", "a=1");
        var classLoader = new JarMemoryClassLoader("test", List.of(jar), getClass().getClassLoader());
        classLoader.close();
        assertNull(classLoader.getResource("conf/driver.properties"));
    }

    private static byte[] resourceJar(String path, String content) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (JarOutputStream jos = new JarOutputStream(bos)) {
            jos.putNextEntry(new JarEntry(path));
            jos.write(content.getBytes(StandardCharsets.UTF_8));
            jos.closeEntry();
        }
        return bos.toByteArray();
    }

    private static String read(java.io.InputStream in) throws IOException {
        assertNotNull(in);
        try (in) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
