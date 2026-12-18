package com.openloom.core.service.impl.file.storage;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.IdUtils;

import java.time.LocalDateTime;

/**
 * 存储键规则与安全校验：键为以 {@code /} 分隔的相对路径，拒绝绝对路径、盘符、反斜杠、{@code ..} 段与 Windows 非法字符。
 */
public final class StorageKeys {
    /**
     * 业务文件键前缀
     */
    public static final String FILE_PREFIX = "file";
    /**
     * 插件资产键前缀
     */
    public static final String PLUGIN_PREFIX = "plugins";
    /**
     * 自定义 JDBC 驱动键前缀
     */
    public static final String JDBC_DRIVER_PREFIX = "jdbc-driver";

    private StorageKeys() {
    }

    /**
     * 业务文件键：file/{yyyy}/{MM}/{dd}/{uuid}
     */
    public static String fileKey(LocalDateTime time) {
        var now = time == null ? LocalDateTime.now() : time;
        return FILE_PREFIX + "/" + now.getYear() + "/" + two(now.getMonthValue()) + "/" + two(now.getDayOfMonth())
                + "/" + IdUtils.getSimpleUUID();
    }

    /**
     * 迁移键：按内容确定（同一 hash+size 重复执行得到同一键，天然幂等）：file/{yyyy}/{MM}/{dd}/{hash}-{size}
     */
    public static String migrateKey(LocalDateTime time, String hash, long size) {
        var now = time == null ? LocalDateTime.now() : time;
        return FILE_PREFIX + "/" + now.getYear() + "/" + two(now.getMonthValue()) + "/" + two(now.getDayOfMonth())
                + "/" + hash + "-" + size;
    }

    /**
     * 插件资产键：plugins/{pluginId}/{version}/{jarName}
     */
    public static String pluginKey(String pluginId, String version, String jarName) {
        var key = PLUGIN_PREFIX + "/" + pluginId + "/" + version + "/" + jarName;
        validate(key);
        return key;
    }

    /**
     * 自定义驱动键：jdbc-driver/{uuid}/{index}-{fileName}
     */
    public static String driverKey(String uuid, int index, String fileName) {
        requireSingleSegment("uuid", uuid);
        requireSingleSegment("fileName", fileName);
        var key = JDBC_DRIVER_PREFIX + "/" + uuid + "/" + index + "-" + fileName;
        validate(key);
        return key;
    }

    private static void requireSingleSegment(String label, String value) {
        if (value == null || value.isBlank()) {
            throw new BusinessException("驱动存储键" + label + "不能为空");
        }
        if (value.contains("/") || value.contains("\\")) {
            throw new BusinessException("驱动存储键" + label + "不允许包含路径分隔符: " + value);
        }
        if (".".equals(value) || "..".equals(value)) {
            throw new BusinessException("驱动存储键" + label + "不允许是相对路径段: " + value);
        }
    }

    /**
     * 校验存储键合法性，非法即抛业务异常（路径穿越防护）
     *
     * @param key 存储键
     */
    public static void validate(String key) {
        if (key == null || key.isBlank()) {
            throw new BusinessException("存储键不能为空");
        }
        if (key.indexOf('\\') >= 0) {
            throw new BusinessException("存储键不允许包含反斜杠: " + key);
        }
        if (key.startsWith("/") || (key.length() > 1 && key.charAt(1) == ':')) {
            throw new BusinessException("存储键不允许是绝对路径: " + key);
        }
        for (var segment : key.split("/", -1)) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                throw new BusinessException("存储键包含非法路径段: " + key);
            }
            for (int i = 0; i < segment.length(); i++) {
                var c = segment.charAt(i);
                if (c < 0x20 || c == 0x7f || ":*?\"<>|".indexOf(c) >= 0) {
                    throw new BusinessException("存储键包含非法字符: " + key);
                }
            }
        }
    }

    private static String two(int value) {
        return value < 10 ? "0" + value : String.valueOf(value);
    }
}
