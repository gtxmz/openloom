package com.openloom.core.service.impl.dydatasource;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.StringUtils;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarInputStream;
import java.util.jar.Manifest;

/**
 * 解析 JAR 中实现 {@link java.sql.Driver} 的类名列表。
 * <p>扫描口径：先读 {@code META-INF/services/java.sql.Driver} 声明行，再扫顶层 {@code .class}
 * （排除 module-info、META-INF/versions、内部类），逐个用 {@link JarMemoryClassLoader} 以
 * {@code initialize=false} 加载判定，避免解析期触发驱动静态块向 DriverManager 注册。</p>
 * <p>单个类加载失败（依赖缺失等）只跳过该类，不中断整包解析。</p>
 */
public final class DriverJarScanner {
    private static final String DRIVER_SERVICE_FILE = "META-INF/services/java.sql.Driver";

    private DriverJarScanner() {
    }

    /**
     * 解析结果
     *
     * @param classNames   全部 Driver 实现类名（扫描顺序）
     * @param defaultClass 默认驱动类名
     * @param version      JAR MANIFEST 中的 Implementation-Version（缺失为 null）
     */
    public record ScanResult(List<String> classNames, String defaultClass, String version) {
    }

    /**
     * 解析全部 JAR（主包在前）中的驱动实现类
     *
     * @param jars JAR 字节列表
     * @return 解析结果
     * @throws BusinessException 无类文件或未发现 Driver 实现
     */
    public static ScanResult scan(List<byte[]> jars) {
        if (jars == null || jars.isEmpty()) {
            throw new BusinessException("请上传驱动 JAR 文件");
        }
        var services = new LinkedHashSet<String>();
        var candidates = new LinkedHashSet<String>();
        String version = null;
        for (byte[] jar : jars) {
            var meta = readMeta(jar);
            services.addAll(meta.services());
            candidates.addAll(meta.classes());
            if (version == null && StringUtils.isNotEmpty(meta.version())) {
                version = meta.version();
            }
        }
        if (candidates.isEmpty() && services.isEmpty()) {
            throw new BusinessException("JAR 包内未发现类文件");
        }

        var classLoader = new JarMemoryClassLoader("jdbc-driver-scan", jars, DriverJarScanner.class.getClassLoader());
        try {
            var drivers = new LinkedHashSet<String>();
            //服务声明优先判定，其次全类扫描（老驱动可能没有 services 文件）
            var all = new LinkedHashSet<String>();
            all.addAll(services);
            all.addAll(candidates);
            for (String name : all) {
                if (isDriverClass(name, classLoader)) {
                    drivers.add(name);
                }
            }
            if (drivers.isEmpty()) {
                throw new BusinessException("该 JAR 包内未发现 java.sql.Driver 实现");
            }
            return new ScanResult(List.copyOf(drivers), chooseDefault(drivers, services), version);
        } finally {
            classLoader.close();
        }
    }

    private static boolean isDriverClass(String className, ClassLoader classLoader) {
        if (StringUtils.isEmpty(className)) {
            return false;
        }
        try {
            Class<?> clazz = Class.forName(className, false, classLoader);
            int modifiers = clazz.getModifiers();
            return java.sql.Driver.class.isAssignableFrom(clazz)
                    && !clazz.isInterface()
                    && !Modifier.isAbstract(modifiers);
        } catch (Throwable e) {
            //依赖缺失抛 NoClassDefFoundError 等，跳过该类继续判定
            return false;
        }
    }

    private static String chooseDefault(LinkedHashSet<String> drivers, LinkedHashSet<String> services) {
        for (String service : services) {
            if (drivers.contains(service)) {
                return service;
            }
        }
        if (drivers.size() == 1) {
            return drivers.iterator().next();
        }
        return drivers.stream()
                .filter(name -> simpleName(name).contains("Driver"))
                .min(Comparator.comparingInt(name -> packageName(name).length()))
                .orElse(drivers.iterator().next());
    }

    private static ScanMeta readMeta(byte[] jar) {
        var services = new ArrayList<String>();
        var classes = new ArrayList<String>();
        String version = null;
        try (JarInputStream jis = new JarInputStream(new ByteArrayInputStream(jar), false)) {
            Manifest manifest = jis.getManifest();
            if (manifest != null) {
                version = trimToNull(manifest.getMainAttributes().getValue("Implementation-Version"));
            }
            JarEntry entry;
            while ((entry = jis.getNextJarEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                String name = entry.getName().replace('\\', '/');
                if (DRIVER_SERVICE_FILE.equals(name)) {
                    services.addAll(parseServiceLines(readAll(jis)));
                } else if (isTopLevelClass(name)) {
                    classes.add(name.substring(0, name.length() - ".class".length()).replace('/', '.'));
                }
            }
        } catch (IOException e) {
            throw new BusinessException("驱动 JAR 解析失败: " + e.getMessage(), e);
        }
        return new ScanMeta(services, classes, version);
    }

    private static boolean isTopLevelClass(String name) {
        return name.endsWith(".class")
                && !name.startsWith("META-INF/")
                && !name.contains("$")
                && !name.substring(name.lastIndexOf('/') + 1).equals("module-info.class");
    }

    private static List<String> parseServiceLines(byte[] data) {
        var result = new ArrayList<String>();
        for (String line : new String(data, java.nio.charset.StandardCharsets.UTF_8).split("\\R")) {
            String value = line;
            int comment = value.indexOf('#');
            if (comment >= 0) {
                value = value.substring(0, comment);
            }
            value = value.trim();
            if (!value.isEmpty()) {
                result.add(value);
            }
        }
        return result;
    }

    private static byte[] readAll(JarInputStream jis) throws IOException {
        var out = new ByteArrayOutputStream(1024);
        byte[] buffer = new byte[4096];
        int len;
        while ((len = jis.read(buffer)) != -1) {
            out.write(buffer, 0, len);
        }
        return out.toByteArray();
    }

    private static String simpleName(String className) {
        int index = className.lastIndexOf('.');
        return index < 0 ? className : className.substring(index + 1);
    }

    private static String packageName(String className) {
        int index = className.lastIndexOf('.');
        return index < 0 ? "" : className.substring(0, index);
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private record ScanMeta(List<String> services, List<String> classes, String version) {
    }
}
