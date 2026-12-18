package com.openloom.core.service.impl.dydatasource;

import com.openloom.common.exception.BusinessException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 纯内存 JAR 类加载器（child-first）。
 * <p>构造时把全部 JAR 条目读入内存，不持有 JAR 文件句柄，避免 Windows 文件锁与删除等待；
 * 同名类优先取本包（多版本驱动隔离），父类加载器只负责 JDK 与平台基础包。</p>
 * <p>注意：HikariCP 的 {@code setDriverClassName} 会立即实例化驱动类，隔离类加载器下无法走该校验；
 * 建池时必须用本加载器拿到 {@link java.sql.Driver} 实例后包装 DataSource。</p>
 */
public class JarMemoryClassLoader extends ClassLoader implements AutoCloseable {
    /**
     * 条目数上限（防 zip 炸弹）
     */
    public static final int MAX_ENTRIES = 50_000;
    /**
     * 解压总量上限（防 zip 炸弹）
     */
    public static final long MAX_TOTAL_SIZE = 200L * 1024 * 1024;

    /**
     * 父委派白名单：这些前缀必须由平台类加载器提供，保证 JDBC 接口与日志实现共享
     */
    private static final List<String> PARENT_FIRST_PREFIXES = List.of(
            "java.", "javax.", "jdk.", "sun.", "com.sun.",
            "org.slf4j.", "org.apache.logging.", "com.openloom.");

    private final String loaderName;
    private final Map<String, byte[]> entries;

    /**
     * @param loaderName 加载器名称（诊断用，如 jdbc-driver-123）
     * @param jars       全部 JAR 字节（主包在前）
     * @param parent     父类加载器
     */
    public JarMemoryClassLoader(String loaderName, List<byte[]> jars, ClassLoader parent) {
        super(loaderName, parent);
        this.loaderName = loaderName;
        this.entries = readAll(jars);
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        synchronized (getClassLoadingLock(name)) {
            Class<?> loaded = findLoadedClass(name);
            if (loaded == null) {
                if (isParentFirst(name)) {
                    loaded = getParent().loadClass(name);
                } else {
                    try {
                        loaded = findClass(name);
                    } catch (ClassNotFoundException e) {
                        loaded = getParent().loadClass(name);
                    }
                }
            }
            if (resolve) {
                resolveClass(loaded);
            }
            return loaded;
        }
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        byte[] data = entries.get(name.replace('.', '/') + ".class");
        if (data == null) {
            throw new ClassNotFoundException(name);
        }
        return defineClass(name, data, 0, data.length);
    }

    @Override
    public URL getResource(String name) {
        URL own = findResource(name);
        return own != null ? own : getParent().getResource(name);
    }

    @Override
    protected URL findResource(String name) {
        String path = normalize(name);
        return entries.containsKey(path) ? memoryUrl(path) : null;
    }

    @Override
    protected Enumeration<URL> findResources(String name) {
        URL own = findResource(name);
        return own == null ? Collections.emptyEnumeration() : Collections.enumeration(List.of(own));
    }

    @Override
    public InputStream getResourceAsStream(String name) {
        byte[] data = entries.get(normalize(name));
        return data == null ? getParent().getResourceAsStream(name) : new ByteArrayInputStream(data);
    }

    /**
     * 释放内存中的类字节；卸载后本加载器不可再用于加载新类。
     */
    public void close() {
        entries.clear();
    }

    private static boolean isParentFirst(String name) {
        for (String prefix : PARENT_FIRST_PREFIXES) {
            if (name.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private URL memoryUrl(String path) {
        try {
            return URL.of(URI.create("memjar:/" + path), new MemoryUrlHandler(this));
        } catch (MalformedURLException | IllegalArgumentException e) {
            return null;
        }
    }

    private static String normalize(String name) {
        return name.replace('\\', '/');
    }

    private static Map<String, byte[]> readAll(List<byte[]> jars) {
        Map<String, byte[]> store = new HashMap<>();
        int count = 0;
        long total = 0;
        for (byte[] jar : jars) {
            if (jar == null || jar.length == 0) {
                continue;
            }
            try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(jar))) {
                ZipEntry entry;
                while ((entry = zis.getNextEntry()) != null) {
                    if (++count > MAX_ENTRIES) {
                        throw new BusinessException("驱动 JAR 条目数超过上限 " + MAX_ENTRIES);
                    }
                    if (entry.isDirectory()) {
                        continue;
                    }
                    String name = normalize(entry.getName());
                    byte[] data = readEntry(zis, name);
                    total += data.length;
                    if (total > MAX_TOTAL_SIZE) {
                        throw new BusinessException("驱动 JAR 解压总量超过上限 " + (MAX_TOTAL_SIZE / 1024 / 1024) + "MB");
                    }
                    //主包在前，同名条目保留先到者，保证多 JAR 时主包优先
                    store.putIfAbsent(name, data);
                }
            } catch (IOException e) {
                throw new BusinessException("驱动 JAR 读取失败: " + e.getMessage(), e);
            }
        }
        return store;
    }

    private static byte[] readEntry(ZipInputStream zis, String entryName) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
        byte[] buffer = new byte[8192];
        int len;
        while ((len = zis.read(buffer)) != -1) {
            out.write(buffer, 0, len);
        }
        return out.toByteArray();
    }

    /**
     * memjar: 协议处理器：按路径从内存读取条目
     */
    private static final class MemoryUrlHandler extends URLStreamHandler {
        private final JarMemoryClassLoader loader;

        private MemoryUrlHandler(JarMemoryClassLoader loader) {
            this.loader = loader;
        }

        @Override
        protected URLConnection openConnection(URL url) {
            return new URLConnection(url) {
                @Override
                public void connect() {
                    connected = true;
                }

                @Override
                public InputStream getInputStream() throws IOException {
                    String path = url.getPath();
                    if (path.startsWith("/")) {
                        path = path.substring(1);
                    }
                    byte[] data = loader.entries.get(path);
                    if (data == null) {
                        throw new FileNotFoundException(url.toString());
                    }
                    return new ByteArrayInputStream(data);
                }
            };
        }
    }
}
