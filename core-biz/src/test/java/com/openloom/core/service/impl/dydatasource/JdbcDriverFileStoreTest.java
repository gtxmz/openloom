package com.openloom.core.service.impl.dydatasource;

import com.openloom.common.exception.BusinessException;
import com.openloom.common.utils.HashUtils;
import com.openloom.core.domain.dydatasource.SysJdbcDriverFileEntity;
import com.openloom.core.service.file.storage.IStorageBackend;
import com.openloom.core.service.impl.file.storage.StorageBackendSelector;
import com.openloom.core.support.UnsafeAllocator;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 驱动文件统一存储测试：storageKey 读写与校验、删除、历史绝对路径兼容读取与尽力惰性迁移。
 */
class JdbcDriverFileStoreTest {

    @Test
    void storesAndLoadsByStorageKey() throws Exception {
        var backend = new MemoryBackend();
        var store = newStore(backend, new JdbcDriverPaths());
        byte[] bytes = "jar-content".getBytes(StandardCharsets.UTF_8);
        String sha = HashUtils.sha256(bytes);
        String key = store.keyOf("u1", 1, "驱动.jar");
        assertTrue(key.startsWith("jdbc-driver/u1/1-"), key);

        store.store(key, bytes, sha);

        var file = file(9L, 0, "驱动.jar", bytes, sha);
        file.setStorageKey(key);
        assertArrayEquals(bytes, store.load(file));
    }

    @Test
    void rejectsIllegalStorageKey() throws Exception {
        var store = newStore(new MemoryBackend(), new JdbcDriverPaths());
        assertThrows(BusinessException.class, () -> store.keyOf("../escape", 1, "a.jar"));
        assertThrows(BusinessException.class, () -> store.keyOf("u1", 1, "../a.jar"));
    }

    @Test
    void detectsShaMismatchFromStorage() throws Exception {
        var backend = new MemoryBackend();
        var store = newStore(backend, new JdbcDriverPaths());
        byte[] bytes = "jar-content".getBytes(StandardCharsets.UTF_8);
        String key = store.keyOf("u1", 1, "a.jar");
        store.store(key, bytes, HashUtils.sha256(bytes));

        var file = file(1L, 0, "a.jar", bytes, "deadbeef");
        file.setStorageKey(key);
        var ex = assertThrows(BusinessException.class, () -> store.load(file));
        assertTrue(ex.getMessage().contains("SHA-256"), ex.getMessage());
    }

    @Test
    void deleteQuietlyRemovesObjectAndSwallowsErrors() throws Exception {
        var backend = new MemoryBackend();
        var store = newStore(backend, new JdbcDriverPaths());
        byte[] bytes = "jar-content".getBytes(StandardCharsets.UTF_8);
        String key = store.keyOf("u1", 1, "a.jar");
        store.store(key, bytes, HashUtils.sha256(bytes));
        assertTrue(backend.exists(key));

        store.deleteQuietly(key);
        assertFalse(backend.exists(key));
        assertDoesNotThrow(() -> store.deleteQuietly(""));
        assertDoesNotThrow(() -> store.deleteQuietly("../illegal"));
    }

    @Test
    void loadsLegacyPathAndBestEffortMigratesToStorage() throws Exception {
        var backend = new MemoryBackend();
        var legacyPaths = new JdbcDriverPaths() {
            @Override
            public Path resolve(String absolutePath) {
                return Path.of(absolutePath);
            }
        };
        var store = newStore(backend, legacyPaths);
        byte[] bytes = "legacy-jar".getBytes(StandardCharsets.UTF_8);
        Path legacyFile = Files.createTempFile("legacy-driver", ".jar");
        Files.write(legacyFile, bytes);

        var file = file(9L, 0, "legacy.jar", bytes, HashUtils.sha256(bytes));
        file.setPath(legacyFile.toString());

        //db 未注入时迁移回填失败只告警，不影响本次读取
        assertArrayEquals(bytes, store.load(file));
        assertTrue(backend.entrySet().stream().anyMatch(entry -> entry.getKey().startsWith("jdbc-driver/legacy-9/1-")));
    }

    @Test
    void legacyMissingFileGivesClearError() throws Exception {
        var legacyPaths = new JdbcDriverPaths() {
            @Override
            public Path resolve(String absolutePath) {
                return Path.of(absolutePath);
            }
        };
        var store = newStore(new MemoryBackend(), legacyPaths);
        var file = new SysJdbcDriverFileEntity();
        file.setId(1L);
        file.setFileName("missing.jar");
        file.setPath(Path.of(System.getProperty("java.io.tmpdir"), "not-exists-driver-" + System.nanoTime() + ".jar").toString());

        var ex = assertThrows(BusinessException.class, () -> store.load(file));
        assertTrue(ex.getMessage().contains("驱动文件缺失"), ex.getMessage());
    }

    @Test
    void legacyOutOfRootPathIsRejected() throws Exception {
        var rejectingPaths = new JdbcDriverPaths() {
            @Override
            public Path resolve(String absolutePath) {
                throw new IllegalArgumentException("驱动文件路径越界: " + absolutePath);
            }
        };
        var store = newStore(new MemoryBackend(), rejectingPaths);
        var file = new SysJdbcDriverFileEntity();
        file.setId(1L);
        file.setFileName("bad.jar");
        file.setPath("/etc/passwd");

        var ex = assertThrows(BusinessException.class, () -> store.load(file));
        assertTrue(ex.getMessage().contains("越界"), ex.getMessage());
    }

    @Test
    void legacyRecordWithoutAnyLocationGivesClearError() throws Exception {
        var store = newStore(new MemoryBackend(), new JdbcDriverPaths());
        var file = new SysJdbcDriverFileEntity();
        file.setId(1L);
        file.setFileName("empty.jar");

        var ex = assertThrows(BusinessException.class, () -> store.load(file));
        assertTrue(ex.getMessage().contains("缺少存储信息"), ex.getMessage());
    }

    private static SysJdbcDriverFileEntity file(Long id, int sort, String name, byte[] bytes, String sha) {
        var file = new SysJdbcDriverFileEntity();
        file.setId(id);
        file.setDriverId(100L);
        file.setFileName(name);
        file.setSort(sort);
        file.setFileSize((long) bytes.length);
        file.setSha256(sha);
        return file;
    }

    private static JdbcDriverFileStore newStore(IStorageBackend backend, JdbcDriverPaths paths) throws Exception {
        var store = UnsafeAllocator.allocate(JdbcDriverFileStore.class);
        set(store, "backendSelector", new StorageBackendSelector() {
            @Override
            public IStorageBackend current() {
                return backend;
            }
        });
        set(store, "driverPaths", paths);
        return store;
    }

    private static void set(Object target, String field, Object value) throws Exception {
        var declared = target.getClass().getSuperclass() == JdbcDriverFileStore.class
                ? target.getClass().getSuperclass().getDeclaredField(field)
                : JdbcDriverFileStore.class.getDeclaredField(field);
        declared.setAccessible(true);
        declared.set(target, value);
    }

    private static final class MemoryBackend implements IStorageBackend {
        private final Map<String, byte[]> store = new HashMap<>();

        java.util.Set<Map.Entry<String, byte[]>> entrySet() {
            return store.entrySet();
        }

        @Override
        public String type() {
            return TYPE_SHARED;
        }

        @Override
        public void put(String key, InputStream data, long size, String sha256) {
            try {
                store.put(key, data.readAllBytes());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public void put(String key, Path source, String sha256) {
            try {
                store.put(key, Files.readAllBytes(source));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public InputStream get(String key) {
            byte[] bytes = store.get(key);
            if (bytes == null) {
                throw new IllegalStateException("对象不存在: " + key);
            }
            return new ByteArrayInputStream(bytes);
        }

        @Override
        public void getTo(String key, OutputStream out) {
            try {
                out.write(get(key).readAllBytes());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public boolean exists(String key) {
            return store.containsKey(key);
        }

        @Override
        public void delete(String key) {
            store.remove(key);
        }

        @Override
        public List<String> list(String prefix, int limit) {
            return store.keySet().stream().filter(key -> key.startsWith(prefix)).sorted().limit(limit).toList();
        }

        @Override
        public Path ensureLocal(String key, String sha256) {
            byte[] bytes = store.get(key);
            if (bytes == null) {
                throw new IllegalStateException("对象不存在: " + key);
            }
            try {
                Path local = Files.createTempFile("driver-store", ".jar");
                Files.write(local, bytes);
                return local;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public URI directUri(String key, Duration ttl) {
            return null;
        }
    }
}
