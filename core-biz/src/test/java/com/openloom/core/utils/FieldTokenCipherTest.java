package com.openloom.core.utils;

import com.openloom.common.exception.ArgumentException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.bizData.FieldEncryptor;

/**
 * 字符级 token 密文算法的核心语义测试。
 *
 * <p>本类钉住算法层的四条硬约束：加解密往返（含边界码点）、密文格式（6n-1 长度 + 刚性分隔符网格）、
 * "密文包含子串 ⟺ 明文包含对应子串"（子串穷举与小微宇宙双向断言——这是"任意长度搜索不漏检、不误报"的
 * 直接证明）、非法输入四层校验拒绝（存量明文/旧 base64 密文/值域越界/校验位不符）。固定 key/iv 注入，
 * 与生产配置项 open-loom.colum-encrypt.key/iv 同口径。</p>
 */
public class FieldTokenCipherTest {

    /** 测试固定密钥（与生产配置项同口径） */
    private static final String KEY = "eTmN9ApNXWGGiAqa";
    /** 测试固定向量 */
    private static final String IV = "mFEB4WRJhUrAGDGV";
    /** 固定密钥密码器 */
    private static final FieldTokenCipher CIPHER = new FieldTokenCipher(KEY, IV);

    /**
     * 覆盖 ASCII/中文/emoji/混合/空串/长串的加解密往返：读回必须与写入一致
     */
    @Test
    void roundTripAcrossCharacterShapes() {
        for (var plain : List.of("", "a", "abcd", "abcdefgh", "你好", "你好世界",
                "订单编号 A-1024 测试", "😀", "😀😀😀😀", "混排 abc 你好 😀 x",
                "订单编号 ABC-1024 测试😀".repeat(10))) {
            assertEquals(plain, CIPHER.decrypt(CIPHER.encrypt(plain)), "往返失败：" + plain);
        }
        assertNull(CIPHER.encrypt(null), "null 明文不加密");
        assertNull(CIPHER.decrypt(null), "null 密文不解密");
    }

    /**
     * 边界码点往返：最小码点、最大 BMP、孤立代理、补充平面首尾码点
     */
    @Test
    void roundTripBoundaryCodePoints() {
        for (var plain : new String[]{"\u0000", "\u0001", "\uFFFF", "\uD7FF", "\uE000",
                "\uD800", "\uDFFF", new String(Character.toChars(0x10000)),
                new String(Character.toChars(0x10FFFF)), "a\u0000b", "😀\uD800😀"}) {
            assertEquals(plain, CIPHER.decrypt(CIPHER.encrypt(plain)), "边界码点往返失败");
        }
    }

    /**
     * 密文格式：长度恒为 6n-1、不超过膨胀系数上界、分隔符只出现在 ≡5 (mod 6) 位置、token 字符限 base36 小写
     */
    @Test
    void ciphertextFormatIsTokenGrid() {
        for (var plain : List.of("a", "ab", "订单编号 A-1024 测试😀", "😀😀😀")) {
            var cipher = CIPHER.encrypt(plain);
            var n = plain.codePointCount(0, plain.length());
            assertEquals(6 * n - 1, cipher.length(), "密文长度必须为 6n-1：" + plain);
            assertTrue(cipher.length() <= FieldEncryptor.ENCRYPT_LENGTH_RATIO * n, "密文超过膨胀系数上界");
            for (var i = 0; i < cipher.length(); i++) {
                var c = cipher.charAt(i);
                if (i % 6 == 5) {
                    assertEquals('-', c, "位置 " + i + " 必须是分隔符");
                } else {
                    assertTrue((c >= '0' && c <= '9') || (c >= 'a' && c <= 'z'), "token 字符必须为 base36 小写：" + c);
                }
            }
        }
        assertEquals("", CIPHER.encrypt(""), "空串加密为空串");
        assertEquals("", CIPHER.decrypt(""), "空串解密为空串");
    }

    /**
     * 确定性加密口径：固定密钥使同明文同密文（等值查询才能"先加密再比较"命中）；跨实例同密钥一致、异密钥不同
     */
    @Test
    void encryptionIsDeterministicForEqualitySearch() {
        assertEquals(CIPHER.encrypt("same-value"), CIPHER.encrypt("same-value"), "同明文必须同密文");
        assertNotEquals(CIPHER.encrypt("value-a"), CIPHER.encrypt("value-b"), "不同明文不应同密文");
        assertNotEquals("same-value", CIPHER.encrypt("same-value"), "密文不得等于明文");
        var another = new FieldTokenCipher(KEY, IV);
        assertEquals(CIPHER.encrypt("跨实例一致"), another.encrypt("跨实例一致"), "同密钥跨实例必须一致（进程重启后密文可比）");
        var otherKey = new FieldTokenCipher("AAAABBBBCCCCDDDD", IV);
        assertNotEquals(CIPHER.encrypt("payload"), otherKey.encrypt("payload"), "不同密钥不应同密文");
    }

    /**
     * "不漏检"直接证明：样本文本的全部子串（按码点、任意长度含单字符）加密后必须被整串密文包含
     */
    @Test
    void everySubstringHitsByCodePoint() {
        for (var text : List.of("订单AB", "abcdefgh", "混排 abc 你好 😀 x", "😀😀😀", "a-1_b%c 订单A")) {
            var full = CIPHER.encrypt(text);
            for (var sub : allSubstrings(text)) {
                assertTrue(full.contains(CIPHER.encrypt(sub)), "子串 [" + sub + "] 必须命中 [" + text + "]");
            }
        }
    }

    /**
     * 小微宇宙穷举双向断言："密文包含 ⟺ 明文包含"对全部 84 串×84 串成立（无漏检、无跨 token 假阳性）
     */
    @Test
    void containmentIsExactlyPlainSubstringRelation() {
        var universe = smallUniverse();
        for (var x : universe) {
            var cx = CIPHER.encrypt(x);
            for (var y : universe) {
                assertEquals(y.contains(x), CIPHER.encrypt(y).contains(cx),
                        "包含关系必须与明文一致：x=[" + x + "] y=[" + y + "]");
            }
        }
    }

    /**
     * 历史驱动案例：旧滑窗方案漏检/误报的场景在新算法下语义正确
     */
    @Test
    void searchCasesThatOldWindowSchemeMissed() {
        var full = CIPHER.encrypt("订单AB");
        assertTrue(full.contains(CIPHER.encrypt("订单A")), "订单AB 中搜 订单A（旧窗口方案漏检案例）");
        assertTrue(full.contains(CIPHER.encrypt("单A")), "订单AB 中搜 单A");
        assertTrue(full.contains(CIPHER.encrypt("订")), "单字符搜索");
        assertFalse(full.contains(CIPHER.encrypt("订B")), "跨字符搜索（订B 不相邻）不得命中");
    }

    /**
     * 非法输入四层校验拒绝：旧 base64 密文（长度 ≡0 mod 6）、存量明文（长度/分隔符/字符集不符）、
     * 值域越界（zzzzz = 36^5-1 → z ≥ 2^21）、校验位不符（z=0 时 chk(0)=0，'00001' 固定密钥下必然失败）
     */
    @Test
    void invalidCiphertextRejected() {
        assertThrows(IllegalArgumentException.class, () -> CIPHER.decrypt("A".repeat(24)), "旧算法 24 字符密文");
        assertThrows(IllegalArgumentException.class, () -> CIPHER.decrypt("QUJDREVGR0hJSktMTU5PUFFS"), "旧 base64 密文");
        assertThrows(IllegalArgumentException.class, () -> CIPHER.decrypt("你好"), "存量明文：长度不符");
        assertThrows(IllegalArgumentException.class, () -> CIPHER.decrypt("plain-text"), "存量明文：长度不符（长度 10）");
        assertThrows(IllegalArgumentException.class, () -> CIPHER.decrypt("hello world"), "存量明文：分隔符位置是空格");
        assertThrows(IllegalArgumentException.class, () -> CIPHER.decrypt("HELLO"), "字符集不符：大写");
        assertThrows(IllegalArgumentException.class, () -> CIPHER.decrypt("zzzzz"), "值域越界");
        assertThrows(IllegalArgumentException.class, () -> CIPHER.decrypt("00001"), "校验位不符");
    }

    /**
     * 密文结构破坏必拒：分隔符被改、长度被截断（不走静默误读）
     */
    @Test
    void brokenCiphertextRejected() {
        var cipher = CIPHER.encrypt("ab");
        var brokenSeparator = cipher.substring(0, 5) + 'x' + cipher.substring(6);
        assertThrows(IllegalArgumentException.class, () -> CIPHER.decrypt(brokenSeparator), "分隔符被破坏必拒");
        assertThrows(IllegalArgumentException.class,
                () -> CIPHER.decrypt(cipher.substring(0, cipher.length() - 1)), "截断后长度不符必拒");
    }

    /**
     * 密钥/IV 缺失时 fail-fast（防止静默落非预期数据），提示指向配置项
     */
    @Test
    void missingKeyOrIvFailsFast() {
        var noKey = assertThrows(ArgumentException.class, () -> new FieldTokenCipher(null, IV));
        assertTrue(noKey.getMessage().contains("加密存储密钥未配置"), noKey.getMessage());
        var noIv = assertThrows(ArgumentException.class, () -> new FieldTokenCipher(KEY, null));
        assertTrue(noIv.getMessage().contains("加密存储初始化向量未配置"), noIv.getMessage());
    }

    /**
     * 取字符串（按码点）的全部子串，含自身与单码点子串
     *
     * @param s 源字符串
     * @return 子串列表
     */
    private static List<String> allSubstrings(String s) {
        var codePoints = s.codePoints().toArray();
        var result = new ArrayList<String>();
        for (var i = 0; i < codePoints.length; i++) {
            for (var j = i + 1; j <= codePoints.length; j++) {
                result.add(new String(codePoints, i, j - i));
            }
        }
        return result;
    }

    /**
     * 小微宇宙：字母表 {a, b, 你, 😀} 上长度 1..3 的全部字符串（84 个）
     *
     * @return 字符串样本集
     */
    private static List<String> smallUniverse() {
        var alphabet = new int[]{'a', 'b', '你', 0x1F600};
        var result = new ArrayList<String>();
        for (var len = 1; len <= 3; len++) {
            var total = (int) Math.pow(alphabet.length, len);
            for (var index = 0; index < total; index++) {
                var codePoints = new int[len];
                var rest = index;
                for (var k = len - 1; k >= 0; k--) {
                    codePoints[k] = alphabet[rest % alphabet.length];
                    rest /= alphabet.length;
                }
                result.add(new String(codePoints, 0, len));
            }
        }
        return result;
    }
}
