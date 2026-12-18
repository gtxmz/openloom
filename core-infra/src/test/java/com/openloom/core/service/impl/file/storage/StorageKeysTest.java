package com.openloom.core.service.impl.file.storage;

import com.openloom.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 存储键安全校验：路径穿越、绝对路径、盘符与非法字符必须被拒。
 */
class StorageKeysTest {

    @Test
    void rejectsPathTraversal() {
        assertThrows(BusinessException.class, () -> StorageKeys.validate("../etc/passwd"));
        assertThrows(BusinessException.class, () -> StorageKeys.validate("file/../../etc/passwd"));
        assertThrows(BusinessException.class, () -> StorageKeys.validate("file/2026/./x"));
    }

    @Test
    void rejectsAbsolutePaths() {
        assertThrows(BusinessException.class, () -> StorageKeys.validate("/etc/passwd"));
        assertThrows(BusinessException.class, () -> StorageKeys.validate("C:/windows/system32/x"));
        assertThrows(BusinessException.class, () -> StorageKeys.validate("d:\\data\\x"));
    }

    @Test
    void rejectsBackslashAndIllegalChars() {
        assertThrows(BusinessException.class, () -> StorageKeys.validate("file\\2026\\x"));
        assertThrows(BusinessException.class, () -> StorageKeys.validate("file/a\0b"));
        assertThrows(BusinessException.class, () -> StorageKeys.validate("file/a:b"));
        assertThrows(BusinessException.class, () -> StorageKeys.validate("file//x"));
    }

    @Test
    void acceptsNormalKeys() {
        assertDoesNotThrow(() -> StorageKeys.validate("file/2026/12/14/abc.png"));
        assertDoesNotThrow(() -> StorageKeys.validate(StorageKeys.fileKey(null)));
        assertDoesNotThrow(() -> StorageKeys.validate(StorageKeys.pluginKey("demo", "1.0.0", "demo-1.0.0.jar")));
        assertDoesNotThrow(() -> StorageKeys.validate(StorageKeys.driverKey("uuid-1", 1, "中文驱动.jar")));
    }

    @Test
    void rejectsIllegalDriverKeys() {
        assertThrows(BusinessException.class, () -> StorageKeys.driverKey("../escape", 1, "a.jar"));
        assertThrows(BusinessException.class, () -> StorageKeys.driverKey("uuid", 1, "../a.jar"));
        assertThrows(BusinessException.class, () -> StorageKeys.driverKey("uuid", 1, "a\\b.jar"));
        assertThrows(BusinessException.class, () -> StorageKeys.driverKey("uuid", 1, "a:b.jar"));
    }
}
