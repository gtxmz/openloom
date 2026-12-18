package com.openloom.core.utils;

import com.openloom.common.utils.HashUtils;
import com.openloom.common.utils.PasswordUtils;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 密码哈希工具类测试。
 *
 * <p>钉住双格式校验口径：新格式为bcrypt（60字符、$2前缀、随机盐，盐参数被忽略）；
 * 历史格式保持sha256(密码+盐+用户ID)原拼接式——盐为null时按字符串"null"参与拼接，
 * 不做空值归一化（归一化会与存量哈希口径漂移，测试钉住此行为）。</p>
 */
class PasswordUtilsTest {
    @Test
    void encodeProducesBcryptFormat() {
        var hash = PasswordUtils.encode("Test1234");
        assertEquals(60, hash.length());
        assertTrue(hash.startsWith("$2"));
        assertTrue(PasswordUtils.isBcrypt(hash));
        assertFalse(PasswordUtils.isLegacy(hash));
    }

    @Test
    void encodeUsesRandomSalt() {
        // bcrypt自带随机盐：同一明文两次编码结果不同
        assertNotEquals(PasswordUtils.encode("Test1234"), PasswordUtils.encode("Test1234"));
    }

    @Test
    void matchesBcryptHash() {
        var hash = PasswordUtils.encode("Test1234");
        // bcrypt格式忽略盐与用户ID参数
        assertTrue(PasswordUtils.matches("Test1234", hash, null, null));
        assertTrue(PasswordUtils.matches("Test1234", hash, PasswordUtils.BCRYPT_SALT, 8001L));
        assertFalse(PasswordUtils.matches("Wrong1234", hash, PasswordUtils.BCRYPT_SALT, 8001L));
    }

    @Test
    void matchesLegacySha256Hash() {
        var legacy = HashUtils.sha256("Test1234" + "salt42" + 8001L);
        assertTrue(PasswordUtils.isLegacy(legacy));
        assertFalse(PasswordUtils.isBcrypt(legacy));
        assertTrue(PasswordUtils.matches("Test1234", legacy, "salt42", 8001L));
        assertFalse(PasswordUtils.matches("Wrong1234", legacy, "salt42", 8001L));
    }

    @Test
    void legacySaltKeepsRawConcatenation() {
        // 历史口径：盐为null时按字符串"null"拼接，空串不等价于null（不做归一化）
        var legacyNullSalt = HashUtils.sha256("Test1234" + null + 8001L);
        assertTrue(PasswordUtils.matches("Test1234", legacyNullSalt, null, 8001L));
        assertFalse(PasswordUtils.matches("Test1234", legacyNullSalt, "", 8001L));
    }

    @Test
    void isLegacyBoundaries() {
        assertFalse(PasswordUtils.isLegacy(null));
        assertFalse(PasswordUtils.isLegacy(""));
        assertFalse(PasswordUtils.isLegacy("a".repeat(63)));
        assertTrue(PasswordUtils.isLegacy("a".repeat(64)));
        assertFalse(PasswordUtils.isLegacy("a".repeat(65)));
        // $2前缀优先判定为bcrypt，即便长度恰好64
        assertFalse(PasswordUtils.isLegacy("$2" + "a".repeat(62)));
    }

    @Test
    void matchesRejectsEmptyInput() {
        var hash = PasswordUtils.encode("Test1234");
        assertFalse(PasswordUtils.matches(null, hash, null, null));
        assertFalse(PasswordUtils.matches("", hash, null, null));
        assertFalse(PasswordUtils.matches("Test1234", null, null, null));
        assertFalse(PasswordUtils.matches("Test1234", "", null, null));
    }
}
