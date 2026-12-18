package com.openloom.core.domain.configSync;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.JsonUtils;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.zip.GZIPInputStream;

/**
 * 同步包编解码：HTTP 包体与离线文件共用同一份结构与解析入口。
 * <p>
 * 写入统一为 JSON 文本（离线文件便于人工查看与传递）；读取按 gzip 魔数自适应，
 * 因此「HTTP 传输的 gzip 包」与「导出的 JSON 文件」都能从同一入口解析。
 */
public final class SyncPackageCodec {
    /**
     * 离线包文件名前缀：导出与导入据此识别本功能生成的文件，拒绝把任意文件当同步包读入
     */
    public static final String FILE_PREFIX = "config-sync-";
    /**
     * 离线包文件名中的时间戳格式
     */
    public static final DateTimeFormatter FILE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    /**
     * gzip 魔数首字节
     */
    private static final int GZIP_MAGIC_FIRST = 0x1f;
    /**
     * gzip 魔数次字节
     */
    private static final int GZIP_MAGIC_SECOND = 0x8b;
    /**
     * 解压后最大字节数：同步包为配置文本，超过该体积视为异常载荷，防止高压缩比报文解压打爆堆
     */
    private static final int MAX_UNCOMPRESSED_BYTES = 32 * 1024 * 1024;
    /**
     * 解压读取缓冲区大小
     */
    private static final int UNZIP_BUFFER_SIZE = 8192;

    private SyncPackageCodec() {
    }

    /**
     * 生成离线包文件名（导出与上传入库共用，前缀保证导入侧能识别本功能生成的文件）
     *
     * @param tag 文件名中段标识（如 export、import）
     * @return 形如 {@code config-sync-export-20261028-110000.json} 的文件名
     */
    public static String fileName(String tag) {
        return FILE_PREFIX + tag + "-" + LocalDateTime.now().format(FILE_TIME_FORMATTER) + ".json";
    }

    /**
     * 序列化同步包为 JSON 字节
     *
     * @param pkg 同步包
     * @return UTF-8 编码的 JSON 字节
     */
    public static byte[] write(SyncPackage pkg) {
        return JsonUtils.serialize(pkg).getBytes(StandardCharsets.UTF_8);
    }

    /**
     * 解析同步包（gzip 压缩体自动解压）
     *
     * @param bytes 包字节
     * @return 同步包
     */
    public static SyncPackage read(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new BusinessException("同步包为空");
        }
        var json = new String(ungzip(bytes), StandardCharsets.UTF_8);
        try {
            return JsonUtils.deserialize(json, SyncPackage.class);
        } catch (Exception e) {
            throw new BusinessException("同步包格式不正确：" + e.getMessage());
        }
    }

    /**
     * 解析任意 JSON 载荷（gzip 压缩体自动解压）：接收端非包体接口复用同一传输形态
     *
     * @param bytes 请求字节
     * @param clazz 目标类型
     * @param <T>   目标类型
     * @return 反序列化结果，载荷为空返回 null
     */
    public static <T> T readPayload(byte[] bytes, Class<T> clazz) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        var json = new String(ungzip(bytes), StandardCharsets.UTF_8);
        try {
            return JsonUtils.deserialize(json, clazz);
        } catch (Exception e) {
            throw new BusinessException("请求载荷格式不正确：" + e.getMessage());
        }
    }

    /**
     * 按 gzip 魔数判断并解压
     *
     * @param bytes 原始字节
     * @return 解压后的字节（非 gzip 原样返回）
     */
    private static byte[] ungzip(byte[] bytes) {
        if (bytes.length < 2
                || (bytes[0] & 0xff) != GZIP_MAGIC_FIRST
                || (bytes[1] & 0xff) != GZIP_MAGIC_SECOND) {
            return bytes;
        }
        try (var in = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
            var out = new ByteArrayOutputStream(Math.min(bytes.length * 4, 1 << 20));
            var buffer = new byte[UNZIP_BUFFER_SIZE];
            var total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > MAX_UNCOMPRESSED_BYTES) {
                    throw new BusinessException("同步包解压后超过"
                            + (MAX_UNCOMPRESSED_BYTES / 1024 / 1024) + "MB上限，已拒绝");
                }
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } catch (IOException e) {
            throw new BusinessException("同步包解压失败：" + e.getMessage());
        }
    }
}
