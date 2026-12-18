package com.openloom.core.service.impl.file.storage;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.HashUtils;
import com.openloom.common.utils.StringUtils;
import com.openloom.core.service.file.storage.IStorageBackend;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * 共享存储卷后端（默认）：文件落在 {@code open-loom.storage.shared.root}（缺省 /home/openloom/upload）。
 * <p>写入先落同目录临时文件再原子移动，避免读方看到半截内容；不支持原子移动时回退覆盖并按 sha256 复核。</p>
 */
@Slf4j
@Component
public class LocalSharedStorageBackend implements IStorageBackend {
    @Inject
    private StorageRootResolver rootResolver;

    @Override
    public String type() {
        return TYPE_SHARED;
    }

    @Override
    public void put(String key, InputStream data, long size, String sha256) {
        StorageKeys.validate(key);
        Path tmp = null;
        try {
            Path target = resolve(key);
            Files.createDirectories(target.getParent());
            tmp = Files.createTempFile(target.getParent(), ".upload-", ".tmp");
            long written;
            try (var out = Files.newOutputStream(tmp)) {
                written = data.transferTo(out);
            }
            if (size >= 0 && written != size) {
                throw new BusinessException("写入文件大小不一致: 期望" + size + "实际" + written);
            }
            verifySha256(tmp, sha256);
            moveIntoPlace(tmp, target, sha256);
        } catch (IOException e) {
            throw new BusinessException("写入存储失败: " + e.getMessage(), e);
        } finally {
            deleteQuietly(tmp);
        }
    }

    @Override
    public void put(String key, Path source, String sha256) {
        StorageKeys.validate(key);
        Path tmp = null;
        try {
            Path target = resolve(key);
            Files.createDirectories(target.getParent());
            tmp = Files.createTempFile(target.getParent(), ".upload-", ".tmp");
            Files.copy(source, tmp, StandardCopyOption.REPLACE_EXISTING);
            verifySha256(tmp, sha256);
            moveIntoPlace(tmp, target, sha256);
        } catch (IOException e) {
            throw new BusinessException("写入存储失败: " + e.getMessage(), e);
        } finally {
            deleteQuietly(tmp);
        }
    }

    @Override
    public InputStream get(String key) {
        StorageKeys.validate(key);
        try {
            return Files.newInputStream(resolve(key));
        } catch (IOException e) {
            throw new BusinessException("读取存储失败: " + e.getMessage(), e);
        }
    }

    @Override
    public void getTo(String key, OutputStream out) {
        try (var in = get(key)) {
            in.transferTo(out);
        } catch (IOException e) {
            throw new BusinessException("读取存储失败: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean exists(String key) {
        StorageKeys.validate(key);
        return Files.isRegularFile(resolve(key));
    }

    @Override
    public void delete(String key) {
        StorageKeys.validate(key);
        try {
            Files.deleteIfExists(resolve(key));
        } catch (IOException e) {
            throw new BusinessException("删除存储文件失败: " + e.getMessage(), e);
        }
    }

    @Override
    public List<String> list(String prefix, int limit) {
        Path base = resolve(prefix);
        if (!Files.isDirectory(base)) {
            return List.of();
        }
        List<String> keys = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(base, 6)) {
            var matched = stream.filter(Files::isRegularFile).sorted();
            if (limit > 0) {
                matched = matched.limit(limit);
            }
            matched.forEach(path -> keys.add(toKey(path)));
        } catch (IOException e) {
            throw new BusinessException("遍历存储目录失败: " + e.getMessage(), e);
        }
        return keys;
    }

    @Override
    public Path ensureLocal(String key, String sha256) {
        StorageKeys.validate(key);
        Path target = resolve(key);
        if (!Files.isRegularFile(target)) {
            throw new BusinessException("存储文件不存在: " + key);
        }
        verifySha256(target, sha256);
        return target;
    }

    @Override
    public URI directUri(String key, Duration ttl) {
        return resolve(key).toUri();
    }

    /**
     * 键到绝对路径；越出根目录即拒绝（路径穿越防护的第二道校验）
     */
    public Path resolve(String key) {
        Path root = rootResolver.sharedRoot();
        Path resolved = root.resolve(key).normalize();
        if (!resolved.startsWith(root)) {
            throw new BusinessException("存储键越出根目录: " + key);
        }
        return resolved;
    }

    private void moveIntoPlace(Path tmp, Path target, String sha256) throws IOException {
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            verifySha256(target, sha256);
        }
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

    private String toKey(Path path) {
        return rootResolver.sharedRoot().relativize(path.toAbsolutePath().normalize()).toString().replace('\\', '/');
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
}
