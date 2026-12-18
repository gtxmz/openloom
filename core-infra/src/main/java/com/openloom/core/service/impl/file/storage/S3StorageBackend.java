package com.openloom.core.service.impl.file.storage;

import com.openloom.common.constant.ConfigKey;
import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.HashUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.service.config.IConfigService;
import com.openloom.core.service.file.storage.IStorageBackend;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.AbortMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompleteMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.CompletedMultipartUpload;
import software.amazon.awssdk.services.s3.model.CompletedPart;
import software.amazon.awssdk.services.s3.model.CreateMultipartUploadRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.UploadPartRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * S3 兼容对象存储后端（MinIO/Ceph/OSS-S3/AWS）：单 PUT 原子写入。
 * <p>基于 AWS SDK for Java v2（S3 协议事实标准，长期维护），统一使用 path-style 寻址以兼容
 * 自建 MinIO/Ceph 等端点。启用方式：{@code open-loom.storage.type=s3}，凭据读取
 * {@code access-key}/{@code secret-key} 配置项。</p>
 */
@Slf4j
@Component
public class S3StorageBackend implements IStorageBackend {
    /**
     * S3 兼容服务未配置区域时的缺省值
     */
    private static final String DEFAULT_REGION = "us-east-1";
    /**
     * S3 单页最大键数
     */
    private static final int MAX_PAGE_KEYS = 1000;
    /**
     * 分片上传默认阈值：超过 64MB 自动改用 multipart
     */
    private static final long DEFAULT_MULTIPART_THRESHOLD = 64L * 1024 * 1024;
    /**
     * 分片上传默认分片大小
     */
    private static final long DEFAULT_MULTIPART_PART_SIZE = 8L * 1024 * 1024;
    /**
     * S3 协议要求除最后一片外每片不小于 5MB
     */
    private static final long MIN_MULTIPART_PART_SIZE = 5L * 1024 * 1024;
    /**
     * 单片大小上限：防止配置过大导致单次读取占用过多堆内存
     */
    private static final long MAX_MULTIPART_PART_SIZE = 128L * 1024 * 1024;

    @Inject
    private IConfigService configService;
    @Inject
    private StorageRootResolver rootResolver;

    private volatile S3Client client;
    private volatile S3Presigner presigner;
    private volatile S3Settings clientSettings;
    private volatile S3Settings presignerSettings;

    @Override
    public String type() {
        return TYPE_S3;
    }

    @Override
    public void put(String key, InputStream data, long size, String sha256) {
        StorageKeys.validate(key);
        Path tmp = null;
        try {
            // 先落本地临时文件：大小与 sha256 在本地核对后再上传，避免把损坏内容写进对象存储
            Path cacheDir = Files.createDirectories(rootResolver.localCacheRoot().resolve(".upload"));
            tmp = Files.createTempFile(cacheDir, "s3-", ".tmp");
            long written;
            try (var out = Files.newOutputStream(tmp)) {
                written = data.transferTo(out);
            }
            if (size >= 0 && written != size) {
                throw new BusinessException("写入文件大小不一致: 期望" + size + "实际" + written);
            }
            verifySha256(tmp, sha256);
            upload(tmp, key);
        } catch (IOException e) {
            throw new BusinessException("写入对象存储失败: " + e.getMessage(), e);
        } finally {
            deleteQuietly(tmp);
        }
    }

    @Override
    public void put(String key, Path source, String sha256) {
        StorageKeys.validate(key);
        verifySha256(source, sha256);
        upload(source, key);
    }

    @Override
    public InputStream get(String key) {
        StorageKeys.validate(key);
        try {
            return s3().getObject(GetObjectRequest.builder()
                    .bucket(bucket())
                    .key(objectName(key))
                    .build());
        } catch (Exception e) {
            throw new BusinessException("读取对象存储失败: " + e.getMessage(), e);
        }
    }

    @Override
    public void getTo(String key, OutputStream out) {
        try (var in = get(key)) {
            in.transferTo(out);
        } catch (IOException e) {
            throw new BusinessException("读取对象存储失败: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean exists(String key) {
        StorageKeys.validate(key);
        try {
            s3().headObject(HeadObjectRequest.builder().bucket(bucket()).key(objectName(key)).build());
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return false;
            }
            throw new BusinessException("查询对象存储失败: " + e.getMessage(), e);
        }
    }

    @Override
    public void delete(String key) {
        StorageKeys.validate(key);
        try {
            s3().deleteObject(DeleteObjectRequest.builder().bucket(bucket()).key(objectName(key)).build());
        } catch (Exception e) {
            throw new BusinessException("删除对象存储文件失败: " + e.getMessage(), e);
        }
    }

    @Override
    public List<String> list(String prefix, int limit) {
        String fullPrefix = objectName(prefix);
        List<String> keys = new ArrayList<>();
        String token = null;
        try {
            do {
                var request = ListObjectsV2Request.builder()
                        .bucket(bucket())
                        .prefix(fullPrefix)
                        .maxKeys(limit > 0 ? limit : MAX_PAGE_KEYS)
                        .continuationToken(token)
                        .build();
                var response = s3().listObjectsV2(request);
                for (var object : response.contents()) {
                    keys.add(unprefixed(object.key()));
                    if (limit > 0 && keys.size() >= limit) {
                        return keys;
                    }
                }
                token = Boolean.TRUE.equals(response.isTruncated()) ? response.nextContinuationToken() : null;
            } while (token != null);
        } catch (Exception e) {
            throw new BusinessException("遍历对象存储失败: " + e.getMessage(), e);
        }
        return keys;
    }

    @Override
    public Path ensureLocal(String key, String sha256) {
        StorageKeys.validate(key);
        Path target = localPath(key);
        if (Files.isRegularFile(target)) {
            try {
                verifySha256(target, sha256);
                return target;
            } catch (BusinessException e) {
                //本地缓存与期望内容不一致：删除后重新下载
                deleteQuietly(target);
            }
        }
        Path tmp = null;
        try {
            Files.createDirectories(target.getParent());
            tmp = Files.createTempFile(target.getParent(), ".download-", ".tmp");
            try (var in = get(key); var out = Files.newOutputStream(tmp)) {
                in.transferTo(out);
            }
            verifySha256(tmp, sha256);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            return target;
        } catch (IOException e) {
            throw new BusinessException("下载对象存储文件失败: " + e.getMessage(), e);
        } finally {
            deleteQuietly(tmp);
        }
    }

    @Override
    public URI directUri(String key, Duration ttl) {
        StorageKeys.validate(key);
        try {
            var expiry = ttl == null ? Duration.ofHours(1) : ttl;
            var presigned = presigner().presignGetObject(GetObjectPresignRequest.builder()
                    .signatureDuration(expiry)
                    .getObjectRequest(GetObjectRequest.builder()
                            .bucket(bucket())
                            .key(objectName(key))
                            .build())
                    .build());
            return presigned.url().toURI();
        } catch (Exception e) {
            throw new BusinessException("生成对象存储直链失败: " + e.getMessage(), e);
        }
    }

    /**
     * 上传文件：超过分片阈值走 multipart，避免大文件单次 PUT 的长连接超时；失败自动中止残留分片
     */
    private void upload(Path file, String key) {
        long size;
        try {
            size = Files.size(file);
        } catch (IOException e) {
            throw new BusinessException("读取待上传文件失败: " + e.getMessage(), e);
        }
        var threshold = multipartThreshold();
        if (threshold > 0 && size > threshold) {
            uploadMultipart(file, key, size);
            return;
        }
        try {
            s3().putObject(PutObjectRequest.builder()
                            .bucket(bucket())
                            .key(objectName(key))
                            .contentType("application/octet-stream")
                            .build(),
                    RequestBody.fromFile(file));
        } catch (Exception e) {
            throw new BusinessException("写入对象存储失败: " + e.getMessage(), e);
        }
    }

    /**
     * 分片上传：按分片大小顺序读取本地文件逐片上传，全部成功后合并；任一失败中止上传避免残留分片
     */
    private void uploadMultipart(Path file, String key, long size) {
        var objectName = objectName(key);
        var partSize = multipartPartSize();
        var uploadId = s3().createMultipartUpload(CreateMultipartUploadRequest.builder()
                .bucket(bucket())
                .key(objectName)
                .contentType("application/octet-stream")
                .build()).uploadId();
        var parts = new ArrayList<CompletedPart>();
        try (var in = Files.newInputStream(file)) {
            var buffer = new byte[(int) partSize];
            int partNumber = 1;
            int read;
            while ((read = in.readNBytes(buffer, 0, buffer.length)) > 0) {
                var response = s3().uploadPart(UploadPartRequest.builder()
                                .bucket(bucket())
                                .key(objectName)
                                .uploadId(uploadId)
                                .partNumber(partNumber)
                                .contentLength((long) read)
                                .build(),
                        RequestBody.fromBytes(Arrays.copyOf(buffer, read)));
                parts.add(CompletedPart.builder().partNumber(partNumber).eTag(response.eTag()).build());
                partNumber++;
            }
            if (parts.isEmpty()) {
                throw new BusinessException("分片上传失败：文件内容为空");
            }
            s3().completeMultipartUpload(CompleteMultipartUploadRequest.builder()
                    .bucket(bucket())
                    .key(objectName)
                    .uploadId(uploadId)
                    .multipartUpload(CompletedMultipartUpload.builder().parts(parts).build())
                    .build());
            log.debug("分片上传完成: key={}, size={}, parts={}", key, size, parts.size());
        } catch (Exception e) {
            abortMultipart(objectName, uploadId);
            throw new BusinessException("分片上传对象存储失败: " + e.getMessage(), e);
        }
    }

    private void abortMultipart(String objectName, String uploadId) {
        try {
            s3().abortMultipartUpload(AbortMultipartUploadRequest.builder()
                    .bucket(bucket())
                    .key(objectName)
                    .uploadId(uploadId)
                    .build());
        } catch (Exception e) {
            log.warn("中止分片上传失败，可能残留分片 uploadId={}: {}", uploadId, e.getMessage());
        }
    }

    /**
     * 分片阈值：小于等于 0 表示关闭分片（始终单次 PUT）
     */
    private long multipartThreshold() {
        return readSizeConfig(ConfigKey.STORAGE_S3_MULTIPART_THRESHOLD, DEFAULT_MULTIPART_THRESHOLD, 0);
    }

    /**
     * 分片大小：低于 5MB 或高于 128MB 时按边界收敛
     */
    private long multipartPartSize() {
        var value = readSizeConfig(ConfigKey.STORAGE_S3_MULTIPART_PART_SIZE, DEFAULT_MULTIPART_PART_SIZE,
                MIN_MULTIPART_PART_SIZE);
        return Math.min(value, MAX_MULTIPART_PART_SIZE);
    }

    private long readSizeConfig(String key, long defaultValue, long minimum) {
        var raw = configService.getString(key);
        if (StringUtils.isEmpty(raw)) {
            return defaultValue;
        }
        try {
            var value = Long.parseLong(raw.trim());
            return minimum > 0 ? Math.max(value, minimum) : value;
        } catch (NumberFormatException e) {
            log.warn("配置[{}]不是合法数字，按默认值处理: {}", key, raw);
            return defaultValue;
        }
    }

    /**
     * S3 客户端：按当前配置指纹懒构建并复用；配置变化时重建并关闭旧实例
     */
    private S3Client s3() {
        var settings = settings();
        var cached = client;
        if (cached != null && settings.equals(clientSettings)) {
            return cached;
        }
        synchronized (this) {
            if (client != null && settings.equals(clientSettings)) {
                return client;
            }
            closeQuietly(client);
            client = S3Client.builder()
                    .endpointOverride(settings.endpoint())
                    .region(Region.of(settings.region()))
                    .credentialsProvider(settings.credentialsProvider())
                    .serviceConfiguration(pathStyle())
                    .httpClientBuilder(UrlConnectionHttpClient.builder())
                    .build();
            clientSettings = settings;
            return client;
        }
    }

    /**
     * 预签名器：直链生成仅用于插件资产加速，同样支持 path-style 端点
     */
    private S3Presigner presigner() {
        var settings = settings();
        var cached = presigner;
        if (cached != null && settings.equals(presignerSettings)) {
            return cached;
        }
        synchronized (this) {
            if (presigner != null && settings.equals(presignerSettings)) {
                return presigner;
            }
            closeQuietly(presigner);
            presigner = S3Presigner.builder()
                    .endpointOverride(settings.endpoint())
                    .region(Region.of(settings.region()))
                    .credentialsProvider(settings.credentialsProvider())
                    .serviceConfiguration(pathStyle())
                    .build();
            presignerSettings = settings;
            return presigner;
        }
    }

    private S3Settings settings() {
        var endpoint = normalizeEndpoint(require(ConfigKey.STORAGE_S3_ENDPOINT));
        var accessKey = require(ConfigKey.STORAGE_S3_ACCESS_KEY);
        var secretKey = require(ConfigKey.STORAGE_S3_SECRET_KEY);
        var region = configService.getString(ConfigKey.STORAGE_S3_REGION);
        var regionId = StringUtils.isEmpty(region) ? DEFAULT_REGION : region.trim();
        return new S3Settings(endpoint, regionId, accessKey, secretKey);
    }

    /**
     * 端点补全协议：自建服务常省略 scheme，缺省按 http 处理（AWS 端点请显式写 https）
     */
    private static URI normalizeEndpoint(String endpoint) {
        var value = endpoint.contains("://") ? endpoint : "http://" + endpoint;
        return URI.create(value);
    }

    private static S3Configuration pathStyle() {
        return S3Configuration.builder().pathStyleAccessEnabled(true).build();
    }

    private String bucket() {
        return require(ConfigKey.STORAGE_S3_BUCKET);
    }

    /**
     * 对象名 = 前缀/key
     */
    private String objectName(String key) {
        var prefix = normalizedPrefix();
        return prefix.isEmpty() ? key : prefix + "/" + key;
    }

    private String unprefixed(String objectName) {
        var prefix = normalizedPrefix();
        if (prefix.isEmpty()) {
            return objectName;
        }
        var head = prefix + "/";
        return objectName.startsWith(head) ? objectName.substring(head.length()) : objectName;
    }

    private String normalizedPrefix() {
        var prefix = configService.getString(ConfigKey.STORAGE_S3_PREFIX);
        if (StringUtils.isEmpty(prefix)) {
            return "";
        }
        var normalized = prefix.trim();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private Path localPath(String key) {
        Path root = rootResolver.localCacheRoot();
        Path resolved = root.resolve(key).normalize();
        if (!resolved.startsWith(root)) {
            throw new BusinessException("存储键越出本地缓存目录: " + key);
        }
        return resolved;
    }

    private String require(String configKey) {
        var value = configService.getString(configKey);
        if (StringUtils.isEmpty(value)) {
            throw new BusinessException("对象存储配置缺失: " + configKey);
        }
        return value.trim();
    }

    private static void verifySha256(Path file, String sha256) {
        if (StringUtils.isEmpty(sha256)) {
            return;
        }
        String actual = HashUtils.sha256(file.toFile());
        if (!sha256.equalsIgnoreCase(actual)) {
            throw new BusinessException("文件校验失败（SHA-256 不一致）: " + file.getFileName());
        }
    }

    private static void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            log.debug("清理临时文件失败: {}", path, e);
        }
    }

    private static void closeQuietly(AutoCloseable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception e) {
            log.debug("关闭 S3 客户端失败: {}", e.getMessage());
        }
    }

    /**
     * 客户端配置指纹：端点/区域/凭据任一变化即重建客户端
     */
    private record S3Settings(URI endpoint, String region, String accessKey, String secretKey) {
        StaticCredentialsProvider credentialsProvider() {
            return StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey));
        }

        @Override
        public String toString() {
            return "S3Settings[endpoint=" + endpoint + ", region=" + region + "]";
        }
    }
}
