package com.openloom.core.service.file.storage;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/**
 * 文件存储后端：以与部署形态无关的相对 key 读写文件（本地共享卷 / S3 兼容对象存储）。
 * <p>key 必须经 {@code StorageKeys} 校验后再传入实现：拒绝绝对路径、盘符、反斜杠与 {@code ..} 段。</p>
 */
public interface IStorageBackend {
    /**
     * 共享存储卷后端类型
     */
    String TYPE_SHARED = "shared";
    /**
     * S3 兼容对象存储后端类型
     */
    String TYPE_S3 = "s3";
    /**
     * 历史记录的本地绝对路径类型（仅读兼容，不再写入）
     */
    String TYPE_LOCAL_ABS = "local-abs";

    /**
     * 后端类型，与 {@code sys_file_path.storage_type} 取值一致
     */
    String type();

    /**
     * 写入输入流；实现须保证同 key 的写入对读方原子可见。
     *
     * @param key    存储键
     * @param data   内容
     * @param size   字节数
     * @param sha256 内容 SHA-256（为空表示不校验）
     */
    void put(String key, InputStream data, long size, String sha256);

    /**
     * 写入本地文件
     *
     * @param key    存储键
     * @param source 源文件
     * @param sha256 内容 SHA-256（为空表示不校验）
     */
    void put(String key, Path source, String sha256);

    /**
     * 打开读取流，调用方负责关闭
     */
    InputStream get(String key);

    /**
     * 流式写出到目标流
     */
    void getTo(String key, OutputStream out);

    /**
     * 判断对象是否存在
     */
    boolean exists(String key);

    /**
     * 删除对象（不存在视为成功）
     */
    void delete(String key);

    /**
     * 列出前缀下的键，按字典序返回
     *
     * @param prefix 键前缀
     * @param limit  上限
     */
    List<String> list(String prefix, int limit);

    /**
     * 确保对象落在本地盘并返回本地路径（随机访问/类加载使用），校验 sha256 后缓存
     *
     * @param key    存储键
     * @param sha256 内容 SHA-256（为空表示不校验）
     */
    Path ensureLocal(String key, String sha256);

    /**
     * 直链（S3 预签名，仅用于插件加速）；不支持的实现返回 null
     */
    URI directUri(String key, Duration ttl);
}
