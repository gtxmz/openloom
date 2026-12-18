package com.openloom.core.strategy;

import com.openloom.common.exception.ArgumentException;
import com.openloom.core.utils.FieldTokenCipher;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 列加密策略（字符级 token 密文）测试。
 *
 * <p>本类钉住策略层契约：encrypt/decrypt 委托 {@link FieldTokenCipher}（与动态业务表 Map 路径
 * 同源同格式、密文双向互解）、null 穿透、解密失败的业务报错口径（指引人工处理），以及
 * easy-query 引擎对 like 入参的处理（剥首尾 % → 整体加密 → 按原样补回 %，见 EasyJdbcExecutorUtil）
 * 下的任意长度精确命中语义。算法本身的 FPE/校验位/格式细节由 FieldTokenCipherTest 覆盖，本类不重复。</p>
 */
class FieldTokenEncryptionStrategyTest {

    /** 测试固定密钥/向量：16 字符，与生产配置项 open-loom.colum-encrypt.key/iv 同口径 */
    private static final FieldTokenCipher CIPHER = new FieldTokenCipher("eTmN9ApNXWGGiAqa", "mFEB4WRJhUrAGDGV");

    /** 注入固定密钥的策略实例（绕过 Solon 配置读取） */
    private static final FieldTokenEncryptionStrategy STRATEGY = new FieldTokenEncryptionStrategy(CIPHER);

    /** 测试属性名（错误定位断言用） */
    private static final String FIELD = "secret";

    /**
     * 加密单值
     *
     * @param plaintext 明文
     * @return 密文
     */
    private static String encrypt(Object plaintext) {
        return (String) STRATEGY.encrypt(String.class, FIELD, plaintext);
    }

    /**
     * 解密单值
     *
     * @param ciphertext 密文
     * @return 明文
     */
    private static String decrypt(Object ciphertext) {
        return (String) STRATEGY.decrypt(String.class, FIELD, ciphertext);
    }

    /**
     * 模拟 easy-query 引擎对 like 入参的处理（EasyJdbcExecutorUtil.toValue）：
     * 剥去首尾 % → 整体加密 → 按原样补回 %
     *
     * @param likeValue like 入参（可含首尾 %）
     * @return like pattern（首尾 % 通配、中段为密文）
     */
    private static String engineLikePattern(String likeValue) {
        var core = likeValue;
        if (core.startsWith("%")) {
            core = core.substring(1);
        }
        if (core.endsWith("%")) {
            core = core.substring(0, core.length() - 1);
        }
        return (likeValue.startsWith("%") ? "%" : "") + encrypt(core) + (likeValue.endsWith("%") ? "%" : "");
    }

    /**
     * 模拟 SQL like 匹配（测试内 pattern 只含首尾 %，其余为字面量密文）
     *
     * @param ciphertext 全文密文
     * @param pattern    {@link #engineLikePattern} 产物
     * @return 是否命中
     */
    private static boolean likeMatches(String ciphertext, String pattern) {
        var core = pattern;
        if (core.startsWith("%")) {
            core = core.substring(1);
        }
        if (core.endsWith("%")) {
            core = core.substring(0, core.length() - 1);
        }
        return ciphertext.contains(core);
    }

    /**
     * 往返与 null 穿透：ASCII/中文/emoji/混合/空串全覆盖；null 明文/密文原样返回 null
     */
    @Test
    void roundTripAcrossCharacterShapes() {
        for (var plain : List.of("", "a", "订单编号 A-1024 测试", "😀", "混排 abc 你好 😀 x")) {
            assertEquals(plain, decrypt(encrypt(plain)), "往返失败：" + plain);
        }
        assertNull(STRATEGY.encrypt(String.class, FIELD, null), "null 明文返回 null");
        assertNull(STRATEGY.decrypt(String.class, FIELD, null), "null 密文返回 null");
    }

    /**
     * 确定性加密（等值查询先加密再比较的前提）+ 与 Map 路径（FieldEncryptor 底层同源密码器）密文双向互解
     */
    @Test
    void deterministicAndInterchangeableWithMapPath() {
        assertEquals(encrypt("同值"), encrypt("同值"), "同明文必须同密文");
        assertNotEquals(encrypt("值a"), encrypt("值b"), "不同明文不应同密文");
        var plain = "跨路径互通 1234";
        assertEquals(plain, CIPHER.decrypt(encrypt(plain)), "策略密文可被 Map 路径同源密码器直接解");
        assertEquals(plain, decrypt(CIPHER.encrypt(plain)), "Map 路径密文可被策略直接解");
    }

    /**
     * 引擎 like 语义命中：任意长度（单字符/单 emoji/组合）精确命中；非明文子串的组合不得命中
     * （token 刚性网格排除跨 token 巧合）；单边通配即前缀/后缀匹配
     */
    @Test
    void engineLikeSemanticsHitAnyLengthNeedle() {
        var full = encrypt("订单AB-1024");
        for (var needle : List.of("订", "A", "4", "单A", "B-1", "订单", "订单AB", "1024")) {
            assertTrue(likeMatches(full, engineLikePattern("%" + needle + "%")),
                    "任意长度子串 [" + needle + "] 必须命中");
        }
        assertFalse(likeMatches(full, engineLikePattern("%订B%")), "非子串组合 [订B] 不得命中");
        assertFalse(likeMatches(full, engineLikePattern("%订单C%")), "非子串组合 [订单C] 不得命中");
        var emoji = encrypt("表情😀测试");
        assertTrue(likeMatches(emoji, engineLikePattern("%😀%")), "单 emoji 命中");
        assertTrue(likeMatches(emoji, engineLikePattern("%😀测%")), "emoji+字符组合命中");
        assertTrue(likeMatches(full, engineLikePattern("订单%")), "前缀匹配（单边通配）");
        assertTrue(likeMatches(full, engineLikePattern("%1024")), "后缀匹配（单边通配）");
    }

    /**
     * 解密失败（策略切换前存量数据/密钥不匹配/旧 base64 密文）抛业务错误并带人工处理指引，不原样透传
     */
    @Test
    void decryptFailureThrowsBusinessError() {
        var failure = assertThrows(ArgumentException.class, () -> decrypt("订单AB"));
        assertTrue(failure.getMessage().contains("加密字段[" + FIELD + "]"), failure.getMessage());
        assertTrue(failure.getMessage().contains("请人工处理"), failure.getMessage());
        assertThrows(ArgumentException.class, () -> decrypt("A".repeat(24)), "旧滑窗 base64 密文（长度 ≡0 mod 6）结构拒绝");
    }

    /**
     * 非 String 输入按 toString 处理（与 AESEncryptionStrategy 同口径，防引擎类型收窄时的 NPE）
     */
    @Test
    void nonStringValueUsesToString() {
        assertEquals("12345", decrypt(STRATEGY.encrypt(String.class, FIELD, 12345)));
    }
}
