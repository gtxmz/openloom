package com.openloom.core.service.impl.hotplug;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.HashUtils;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 插件 jar 校验：全部基于内存字节用 {@link ZipInputStream} 扫描，不打开文件句柄。
 * <p>校验项：大小上限、条目数与解压总量（防 zip 炸弹）、{@code META-INF/solon/*.properties}
 * 声明 {@code solon.plugin}、根目录 {@code plugin-info.properties} 元信息、插件ID与版本格式、
 * 禁止包含宿主 {@code com/openloom/**} 类（宿主契约必须 provided）。</p>
 */
public final class PluginJarInspector {
    /**
     * jar 大小上限（与上传配置 maxFileSize=40mb 兼容，插件单独收紧）
     */
    public static final long MAX_JAR_SIZE = 30L * 1024 * 1024;
    /**
     * 条目数上限
     */
    public static final int MAX_ENTRIES = 5000;
    /**
     * 单条解压上限
     */
    public static final long MAX_ENTRY_SIZE = 10L * 1024 * 1024;
    /**
     * 累计解压上限
     */
    public static final long MAX_TOTAL_SIZE = 200L * 1024 * 1024;

    /**
     * 元信息文件名（jar 根目录）
     */
    public static final String PLUGIN_INFO_FILE = "plugin-info.properties";
    /**
     * 插件ID：小写字母开头，后接小写字母/数字/连字符，总长 2~40
     */
    private static final Pattern PLUGIN_ID_PATTERN = Pattern.compile("^[a-z][a-z0-9-]{1,39}$");

    private PluginJarInspector() {
    }

    /**
     * 插件 jar 元信息
     *
     * @param pluginId      插件ID
     * @param name          插件名称
     * @param version       版本号
     * @param author        作者（可空）
     * @param description   描述（可空）
     * @param pluginClasses solon.plugin 声明的启动类（逗号分隔）
     * @param sha256        字节的 SHA-256
     * @param size          字节数
     */
    public record JarInfo(String pluginId, String name, String version, String author, String description,
                          String pluginClasses, String sha256, long size) {
    }

    /**
     * 校验并解析插件 jar
     *
     * @param bytes jar 字节
     * @return 元信息
     * @throws BusinessException 校验失败
     */
    public static JarInfo inspect(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new BusinessException("插件 jar 内容为空");
        }
        if (bytes.length > MAX_JAR_SIZE) {
            throw new BusinessException("插件 jar 不能超过 " + (MAX_JAR_SIZE / 1024 / 1024) + "MB");
        }

        List<String> pluginClasses = new ArrayList<>();
        Properties pluginInfo = null;
        int entries = 0;
        long total = 0;

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (++entries > MAX_ENTRIES) {
                    throw new BusinessException("插件 jar 条目数超过上限 " + MAX_ENTRIES);
                }
                String name = entry.getName().replace('\\', '/');
                if (name.startsWith("com/openloom/")) {
                    throw new BusinessException("插件不得打包宿主类（com/openloom/** 必须以 provided 引入）: " + name);
                }
                if (entry.isDirectory()) {
                    continue;
                }
                byte[] data = readEntry(zis, name);
                total += data.length;
                if (total > MAX_TOTAL_SIZE) {
                    throw new BusinessException("插件 jar 解压总量超过上限 " + (MAX_TOTAL_SIZE / 1024 / 1024) + "MB");
                }
                if (name.startsWith("META-INF/solon/") && name.endsWith(".properties")) {
                    String declared = parseUtf8Properties(data).getProperty("solon.plugin");
                    if (declared != null) {
                        for (String clz : declared.split(",")) {
                            if (!clz.isBlank()) {
                                pluginClasses.add(clz.trim());
                            }
                        }
                    }
                } else if (PLUGIN_INFO_FILE.equals(name)) {
                    pluginInfo = parseUtf8Properties(data);
                }
            }
        } catch (IOException e) {
            throw new BusinessException("插件 jar 解析失败: " + e.getMessage(), e);
        }

        if (pluginClasses.isEmpty()) {
            throw new BusinessException("插件缺少入口声明：META-INF/solon/*.properties 中必须配置 solon.plugin");
        }
        if (pluginInfo == null) {
            throw new BusinessException("插件缺少元信息文件: 根目录 " + PLUGIN_INFO_FILE);
        }

        String pluginId = require(pluginInfo, "plugin.id");
        String name = require(pluginInfo, "plugin.name");
        String version = require(pluginInfo, "plugin.version");
        if (!PLUGIN_ID_PATTERN.matcher(pluginId).matches()) {
            throw new BusinessException("plugin.id 格式非法（小写字母开头，仅小写字母/数字/连字符，长度 2~40）: " + pluginId);
        }
        if (!VersionComparator.isValid(version)) {
            throw new BusinessException("plugin.version 格式非法（应为 MAJOR.MINOR.PATCH[-QUALIFIER]）: " + version);
        }

        return new JarInfo(pluginId, name, version,
                trimToNull(pluginInfo.getProperty("plugin.author")),
                trimToNull(pluginInfo.getProperty("plugin.description")),
                String.join(",", pluginClasses),
                HashUtils.sha256(bytes),
                bytes.length);
    }

    private static byte[] readEntry(ZipInputStream zis, String entryName) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
        byte[] buffer = new byte[8192];
        long size = 0;
        int len;
        while ((len = zis.read(buffer)) != -1) {
            size += len;
            if (size > MAX_ENTRY_SIZE) {
                throw new BusinessException("插件 jar 单条解压超过 " + (MAX_ENTRY_SIZE / 1024 / 1024) + "MB: " + entryName);
            }
            out.write(buffer, 0, len);
        }
        return out.toByteArray();
    }

    private static Properties parseUtf8Properties(byte[] data) throws IOException {
        Properties properties = new Properties();
        properties.load(new StringReader(new String(data, StandardCharsets.UTF_8)));
        return properties;
    }

    private static String require(Properties properties, String key) {
        String value = trimToNull(properties.getProperty(key));
        if (value == null) {
            throw new BusinessException("插件元信息缺少必填项: " + key);
        }
        return value;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
