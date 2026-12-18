package com.openloom.core.service.impl.bizData;

import com.openloom.core.utils.FieldTokenCipher;

import com.openloom.common.exception.ArgumentException;
import com.openloom.core.domain.bizDesign.EncryptType;
import com.openloom.core.domain.bizDesign.SysBizDataModelFieldEntity;
import com.openloom.core.utils.FieldTokenCipherTest;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.bizData.FieldEncryptor;

/**
 * 业务数据模型加密字段工具层测试。
 *
 * <p>本类钉住的是<b>本工具层的加密边界</b>：三态方式的列长公式（Token 6 倍、AES base64 上界）、
 * 行/列级按字段方式分派（AES 与 Token 同行各自往返）、Token 的 like 任意长度搜索语义（含旧滑窗方案漏检案例）、
 * 解密失败的业务报错口径（存量明文/跨方式密文/密钥不匹配，均须"请人工处理"不静默）。算法本身（token 格式/FPE/
 * 四层校验/子串穷举、AES ECB/GCM）由 {@link FieldTokenCipherTest} 与 AesUtils 侧测试负责；本类用固定
 * key/iv 的密码器与固定 AES 密码注入（绕过 Solon 配置读取），密钥长度与生产配置项（open-loom.colum-encrypt.key/iv、
 * open-loom.aes.pwd）同口径。</p>
 */
class FieldEncryptorTest {

    /** 测试固定密钥密码器（16 字符 key/iv，与生产配置项 open-loom.colum-encrypt.key/iv 同口径） */
    private static final FieldTokenCipher CIPHER = new FieldTokenCipher("eTmN9ApNXWGGiAqa", "mFEB4WRJhUrAGDGV");

    /** 测试固定 AES 密码（16 字符，AES-128 密钥长度） */
    private static final String AES_PWD = "OpenloomAesPwd12";

    /** 错误 AES 密码（GCM 认证标签校验保证必失败） */
    private static final String WRONG_PWD = "WrongPwdA9999999";

    /** 覆盖 ASCII/中文/emoji/混排的明文形状样本（往返与长度上界断言共用） */
    private static final List<String> SHAPES = List.of("", "a", "abcd", "abcdefgh", "你好", "你好世界",
            "订单编号 A-1024 测试", "😀", "😀😀😀😀", "混排 abc 你好 😀 x");

    /**
     * 构造字段元数据实体（仅测试 fieldKey 与加密方式两个属性）
     *
     * @param fieldKey    字段键
     * @param encryptType 加密方式（NONE/AES/TOKEN/null 三态加缺失态）
     * @return 字段实体
     */
    private static SysBizDataModelFieldEntity field(String fieldKey, String encryptType) {
        var entity = new SysBizDataModelFieldEntity();
        entity.setFieldKey(fieldKey);
        entity.setEncryptType(encryptType);
        return entity;
    }

    /**
     * Token 方式加密单值（注入测试密码器的包级入口）
     *
     * @param plaintext 明文
     * @return 密文
     */
    private static String tokenEncrypt(String plaintext) {
        return FieldEncryptor.encryptValue(CIPHER, "test", plaintext);
    }

    /**
     * Token 方式解密单值（注入测试密码器的包级入口）
     *
     * @param ciphertext 密文
     * @return 明文
     */
    private static String tokenDecrypt(String ciphertext) {
        return FieldEncryptor.decryptValue(CIPHER, "test", ciphertext);
    }

    /**
     * Token 方式覆盖 ASCII/中文/emoji/混合/空串/短值/null 的加解密往返：读回必须与写入一致
     */
    @Test
    void roundTripAcrossCharacterShapes() {
        for (var plain : SHAPES) {
            assertEquals(plain, tokenDecrypt(tokenEncrypt(plain)), "往返失败：" + plain);
        }
        assertNull(FieldEncryptor.encryptValue(CIPHER, "test", null), "null 明文不加密");
        assertNull(tokenDecrypt(null), "null 密文不解密");
    }

    /**
     * Token 密文长度公式（DDL 列长依据）：密文长 = 6n-1（n=明文码点数）且 ≤ 6n 膨胀上界
     */
    @Test
    void cipherLengthBoundHolds() {
        assertEquals(1530, FieldEncryptor.columnLength(255, EncryptType.TOKEN), "TEXT 默认 255 的 Token 物理列长");
        assertEquals(255, FieldEncryptor.columnLength(255, EncryptType.NONE), "非加密列原样返回");
        for (var plain : SHAPES) {
            if (plain.isEmpty()) {
                continue;
            }
            var cipher = tokenEncrypt(plain);
            var n = plain.codePointCount(0, plain.length());
            assertEquals(6 * n - 1, cipher.length(), "密文长必须为 6n-1：" + plain);
            assertTrue(cipher.length() <= FieldEncryptor.columnLength(n, EncryptType.TOKEN), "密文超过膨胀系数上界：" + plain);
        }
    }

    /**
     * 三态方式的列长公式固定值：NONE 原样、TOKEN 6 倍、AES = 4×⌈(4len+28)/3⌉（base64 上界，覆盖 ECB/GCM 与 4 字节 UTF-8 上界）
     */
    @Test
    void columnLengthFixedValuesForEachEncryptType() {
        assertEquals(255, FieldEncryptor.columnLength(255, EncryptType.NONE));
        assertEquals(1530, FieldEncryptor.columnLength(255, EncryptType.TOKEN));
        assertEquals(1400, FieldEncryptor.columnLength(255, EncryptType.AES));
        assertEquals(100, FieldEncryptor.columnLength(100, EncryptType.NONE));
        assertEquals(600, FieldEncryptor.columnLength(100, EncryptType.TOKEN));
        assertEquals(572, FieldEncryptor.columnLength(100, EncryptType.AES));
        assertEquals(500, FieldEncryptor.columnLength(500, EncryptType.NONE));
        assertEquals(3000, FieldEncryptor.columnLength(500, EncryptType.TOKEN));
        assertEquals(2704, FieldEncryptor.columnLength(500, EncryptType.AES));
        assertEquals(2000, FieldEncryptor.columnLength(2000, EncryptType.NONE));
        assertEquals(12000, FieldEncryptor.columnLength(2000, EncryptType.TOKEN));
        assertEquals(10704, FieldEncryptor.columnLength(2000, EncryptType.AES));
    }

    /**
     * 物理列长逆向折算固定值（columnLength 的逆运算，系统平台加密列字段行长度归一用）：
     * AES 反推明文逻辑长（208→32、304→50、572→100、2704→500、10704→2000）、TOKEN 整除折算、NONE 恒等
     */
    @Test
    void plainColumnLengthFixedValuesForEachEncryptType() {
        assertEquals(32, FieldEncryptor.plainColumnLength(208, EncryptType.AES));
        assertEquals(50, FieldEncryptor.plainColumnLength(304, EncryptType.AES));
        assertEquals(100, FieldEncryptor.plainColumnLength(572, EncryptType.AES));
        assertEquals(500, FieldEncryptor.plainColumnLength(2704, EncryptType.AES));
        assertEquals(2000, FieldEncryptor.plainColumnLength(10704, EncryptType.AES));
        assertEquals(255, FieldEncryptor.plainColumnLength(1530, EncryptType.TOKEN));
        assertEquals(255, FieldEncryptor.plainColumnLength(255, EncryptType.NONE));
    }

    /**
     * 逆向折算的非法值判定（调用方 fail-open 不动原值的依据）：非该方式膨胀口径的物理长一律 -1，
     * 「columnLength 放大 → plainColumnLength 折算」对连续明文长往返自洽（折算值必须精确可逆）
     */
    @Test
    void plainColumnLengthRejectsNonAmplifiedValues() {
        //非 4 倍数（AES 的 base64 编长不可能出现）
        assertEquals(-1, FieldEncryptor.plainColumnLength(206, EncryptType.AES));
        //4 的倍数但落在膨胀序列的空档（208 与 216 之间）
        assertEquals(-1, FieldEncryptor.plainColumnLength(212, EncryptType.AES));
        //过小/非正
        assertEquals(-1, FieldEncryptor.plainColumnLength(4, EncryptType.AES));
        assertEquals(-1, FieldEncryptor.plainColumnLength(0, EncryptType.AES));
        assertEquals(-1, FieldEncryptor.plainColumnLength(-8, EncryptType.AES));
        //TOKEN 非 6 倍数
        assertEquals(-1, FieldEncryptor.plainColumnLength(1531, EncryptType.TOKEN));
        assertEquals(-1, FieldEncryptor.plainColumnLength(7, EncryptType.TOKEN));
        //往返自洽：连续明文长放大后折算必须回到原值（含 255/500/2000 等既有钉值）
        for (var len : List.of(1, 2, 31, 32, 50, 100, 255, 500, 2000)) {
            assertEquals(len, FieldEncryptor.plainColumnLength(FieldEncryptor.columnLength(len, EncryptType.AES), EncryptType.AES),
                    "AES 往返失败：" + len);
            assertEquals(len, FieldEncryptor.plainColumnLength(FieldEncryptor.columnLength(len, EncryptType.TOKEN), EncryptType.TOKEN),
                    "TOKEN 往返失败：" + len);
        }
    }

    /**
     * Token 确定性加密口径：固定密钥使同明文同密文，等值查询才能「先加密再比较」命中
     */
    @Test
    void encryptionIsDeterministicForEqualitySearch() {
        assertEquals(tokenEncrypt("same-value"), tokenEncrypt("same-value"), "同明文必须同密文");
        assertNotEquals(tokenEncrypt("value-a"), tokenEncrypt("value-b"), "不同明文不应同密文");
        assertNotEquals("same-value", tokenEncrypt("same-value"), "密文不得等于明文");
    }

    /**
     * token like 命中语义 = encrypt(整值) 包含 encrypt(搜索词)：任意长度（含单字符）子串必命中——
     * 含旧滑窗方案会漏检的案例（"订单AB" 中搜 "订单A"）
     */
    @Test
    void likeSearchHitsForAnyLengthNeedle() {
        var fullCipher = tokenEncrypt("订单AB");
        assertTrue(fullCipher.contains(tokenEncrypt("订单A")), "旧滑窗方案漏检案例：订单AB 中搜 订单A");
        assertTrue(fullCipher.contains(tokenEncrypt("单A")), "跨窗口子串");
        assertTrue(fullCipher.contains(tokenEncrypt("订")), "单字符子串");
        var mixedCipher = tokenEncrypt("订单编号 A-1024 测试😀");
        for (var needle : List.of("订单", "单编", "测试", "A-1024", "1", "-", "😀", "试😀", " 测")) {
            assertTrue(mixedCipher.contains(tokenEncrypt(needle)), "任意长度子串 [" + needle + "] 应命中");
        }
        assertFalse(mixedCipher.contains(tokenEncrypt("订单C")), "不存在的子串不得命中");
    }

    /**
     * likePattern 对称剥/补通配符：无 % 即等值密文、首尾 % 原样回补、空词/纯 % 返回 null 表示不过滤
     */
    @Test
    void likePatternIsSymmetricWithWildcards() {
        assertNull(FieldEncryptor.likePattern(CIPHER, null));
        assertNull(FieldEncryptor.likePattern(CIPHER, ""));
        assertNull(FieldEncryptor.likePattern(CIPHER, "%"));
        assertNull(FieldEncryptor.likePattern(CIPHER, "%%"));
        var bare = FieldEncryptor.likePattern(CIPHER, "abcd");
        assertEquals(tokenEncrypt("abcd"), bare, "无通配符时密文与等值加密一致");
        assertEquals("%" + bare + "%", FieldEncryptor.likePattern(CIPHER, "%abcd%"));
        assertEquals("%" + bare, FieldEncryptor.likePattern(CIPHER, "%abcd"));
        assertEquals(bare + "%", FieldEncryptor.likePattern(CIPHER, "abcd%"));
    }

    /**
     * 任意长度搜索词均可生成 pattern：单字符/单中文/单 emoji/词内通配字符全部可用（无最小长度限制）
     */
    @Test
    void likePatternAcceptsAnyLengthNeedle() {
        assertEquals(tokenEncrypt("a"), FieldEncryptor.likePattern(CIPHER, "a"), "单 ASCII 字符");
        assertEquals(tokenEncrypt("你"), FieldEncryptor.likePattern(CIPHER, "你"), "单中文");
        assertEquals(tokenEncrypt("😀"), FieldEncryptor.likePattern(CIPHER, "😀"), "单 emoji");
        assertEquals("%" + tokenEncrypt("a%-c") + "%", FieldEncryptor.likePattern(CIPHER, "%a%-c%"), "词内 % 作为普通字符加密");
        assertEquals(tokenEncrypt("_x-"), FieldEncryptor.likePattern(CIPHER, "_x-"), "词内 _ 与 - 作为普通字符加密");
    }

    /**
     * 行级加解密只动加密标记列：null 值跳过、NONE 与方式缺失列原样、无元数据列原样、非 String 值解密跳过
     */
    @Test
    void rowEncryptDecryptOnlyTouchesMarkedColumns() {
        var fields = List.of(
                field("secret", "TOKEN"),
                field("empty", "TOKEN"),
                field("plain", "NONE"),
                field("unmarked", null));
        Map<String, Object> row = new HashMap<>();
        row.put("secret", "机密内容 1234");
        row.put("empty", null);
        row.put("plain", "保持原样");
        row.put("unmarked", "未标记");
        row.put("other", "不在字段元数据中");
        FieldEncryptor.encryptRow(CIPHER, null, null, fields, row);
        assertNotEquals("机密内容 1234", row.get("secret"), "标记列必须加密");
        assertNull(row.get("empty"), "null 值跳过");
        assertEquals("保持原样", row.get("plain"), "NONE 列不动");
        assertEquals("未标记", row.get("unmarked"), "方式缺失的列不动");
        assertEquals("不在字段元数据中", row.get("other"), "无字段元数据的列不动");
        FieldEncryptor.decryptRow(CIPHER, null, null, fields, row);
        assertEquals("机密内容 1234", row.get("secret"), "往返必须还原");
        assertNull(row.get("empty"));
        assertEquals("保持原样", row.get("plain"));
        assertEquals("未标记", row.get("unmarked"));
        row.put("secret", 12345);
        FieldEncryptor.decryptRow(CIPHER, null, null, fields, row);
        assertEquals(12345, row.get("secret"), "非 String 值跳过解密（防御：非法形态值不参与）");
        //容错：null/空入参不抛（写入路径多处汇聚点直接调用）
        FieldEncryptor.encryptRow(CIPHER, null, null, null, row);
        FieldEncryptor.encryptRow(CIPHER, null, null, List.of(), row);
        FieldEncryptor.encryptRow(CIPHER, null, null, fields, null);
        FieldEncryptor.decryptRow(CIPHER, null, null, null, row);
        FieldEncryptor.decryptRow(CIPHER, null, null, List.of(), row);
        FieldEncryptor.decryptRow(CIPHER, null, null, fields, null);
    }

    /**
     * encryptTypes 只收集非 NONE 的列并保持定义序（查询算子与排序守卫的判据；null/未知方式按 NONE 不收）
     */
    @Test
    void encryptTypesCollectsNonNoneInOrder() {
        var fields = List.of(field("token", "TOKEN"), field("none", "NONE"), field("nil", null),
                field("aes", "AES"), field("unknown", "FOO"));
        var types = FieldEncryptor.encryptTypes(fields);
        assertEquals(List.of("token", "aes"), List.copyOf(types.keySet()), "仅收集非 NONE 且保持定义序");
        assertEquals(EncryptType.TOKEN, types.get("token"));
        assertEquals(EncryptType.AES, types.get("aes"));
        assertTrue(FieldEncryptor.encryptTypes(null).isEmpty());
        assertTrue(FieldEncryptor.encryptTypes(List.of()).isEmpty());
    }

    /**
     * 按加密列字典加密（子表链路只有列名字典、无字段元数据实体）：按字典内方式分派、集合外列不动、null/空串跳过
     */
    @Test
    void encryptColumnsOnlyTouchesNamedColumns() {
        var types = new LinkedHashMap<String, EncryptType>();
        types.put("secret", EncryptType.TOKEN);
        types.put("aesCol", EncryptType.AES);
        types.put("empty", EncryptType.TOKEN);
        types.put("nil", EncryptType.TOKEN);
        Map<String, Object> row = new HashMap<>();
        row.put("secret", "子表密文");
        row.put("aesCol", "子表AES");
        row.put("plain", "原样");
        row.put("empty", "");
        row.put("nil", null);
        FieldEncryptor.encryptColumns(CIPHER, AES_PWD, false, types, row);
        assertNotEquals("子表密文", row.get("secret"), "字典内 Token 列必须加密");
        assertNotEquals("子表AES", row.get("aesCol"), "字典内 AES 列必须加密");
        assertEquals("原样", row.get("plain"), "字典外列不动");
        assertEquals("", row.get("empty"), "空串跳过");
        assertNull(row.get("nil"), "null 值跳过");
        assertEquals("子表密文", tokenDecrypt((String) row.get("secret")));
        assertEquals("子表AES", FieldEncryptor.decryptValue(CIPHER, AES_PWD, false,
                EncryptType.AES, "aesCol", (String) row.get("aesCol")));
    }

    /**
     * AES ECB 注入往返：与 AesUtils 显式密码同源；ECB 确定性（同明文两次加密相等）便于等值核验；
     * null 与空串不加密原样（与 Token 方式对齐）
     */
    @Test
    void aesEcbRoundTripAndDeterminism() {
        var plain = "订单编号 A-1024 测试😀";
        var cipher = FieldEncryptor.encryptValue(null, AES_PWD, false, EncryptType.AES, "aesField", plain);
        assertEquals(plain, FieldEncryptor.decryptValue(null, AES_PWD, false, EncryptType.AES, "aesField", cipher), "ECB 往返必须还原");
        assertEquals(cipher, FieldEncryptor.encryptValue(null, AES_PWD, false, EncryptType.AES, "aesField", plain), "ECB 同明文同密文");
        assertNull(FieldEncryptor.encryptValue(null, AES_PWD, false, EncryptType.AES, "aesField", null), "null 不加密");
        assertEquals("", FieldEncryptor.encryptValue(null, AES_PWD, false, EncryptType.AES, "aesField", ""), "空串不加密");
        assertNull(FieldEncryptor.decryptValue(null, AES_PWD, false, EncryptType.AES, "aesField", null), "null 不解密");
        assertEquals("", FieldEncryptor.decryptValue(null, AES_PWD, false, EncryptType.AES, "aesField", ""), "空串不解密");
    }

    /**
     * AES GCM 注入往返：随机 IV 使两次密文不同，但同一密文必须可解回原值
     */
    @Test
    void aesGcmRoundTrip() {
        var plain = "订单编号 A-1024 测试😀";
        var first = FieldEncryptor.encryptValue(null, AES_PWD, true, EncryptType.AES, "aesField", plain);
        var second = FieldEncryptor.encryptValue(null, AES_PWD, true, EncryptType.AES, "aesField", plain);
        assertNotEquals(first, second, "GCM 随机 IV：两次密文不应相同");
        assertEquals(plain, FieldEncryptor.decryptValue(null, AES_PWD, true, EncryptType.AES, "aesField", first), "GCM 往返必须还原");
        assertEquals(plain, FieldEncryptor.decryptValue(null, AES_PWD, true, EncryptType.AES, "aesField", second), "GCM 往返必须还原");
    }

    /**
     * AES 密文长 ≤ 列长公式上界（ECB/GCM 两模式、各明文形状）：DDL 扩容口径「4×⌈(4len+28)/3⌉」恒覆盖实际密文
     */
    @Test
    void aesCipherLengthFitsColumnLengthFormula() {
        for (var gcm : List.of(false, true)) {
            for (var plain : SHAPES) {
                if (plain.isEmpty()) {
                    continue;
                }
                var cipher = FieldEncryptor.encryptValue(null, AES_PWD, gcm, EncryptType.AES, "aesField", plain);
                var codePoints = plain.codePointCount(0, plain.length());
                assertTrue(cipher.length() <= FieldEncryptor.columnLength(codePoints, EncryptType.AES),
                        "AES(gcm=" + gcm + ") 密文超过列长公式上界：" + plain);
            }
        }
    }

    /**
     * 行级混合分派：同一行内 AES 列与 Token 列按各自方式加密，解密各自还原，未加密列不动
     */
    @Test
    void mixedRowDispatchesPerFieldEncryptType() {
        var fields = List.of(
                field("aesCol", "AES"),
                field("tokenCol", "TOKEN"),
                field("plainCol", "NONE"),
                field("nilCol", null));
        Map<String, Object> row = new HashMap<>();
        row.put("aesCol", "AES 机密 123");
        row.put("tokenCol", "Token 机密 456");
        row.put("plainCol", "原样");
        row.put("nilCol", "未标记");
        FieldEncryptor.encryptRow(CIPHER, AES_PWD, false, fields, row);
        assertNotEquals("AES 机密 123", row.get("aesCol"), "AES 列必须加密");
        assertNotEquals("Token 机密 456", row.get("tokenCol"), "Token 列必须加密");
        assertEquals("原样", row.get("plainCol"));
        assertEquals("未标记", row.get("nilCol"));
        FieldEncryptor.decryptRow(CIPHER, AES_PWD, false, fields, row);
        assertEquals("AES 机密 123", row.get("aesCol"), "AES 列按 AES 还原");
        assertEquals("Token 机密 456", row.get("tokenCol"), "Token 列按 Token 还原");
        assertEquals("原样", row.get("plainCol"));
        assertEquals("未标记", row.get("nilCol"));
    }

    /**
     * 解密失败（存量明文/旧算法密文/跨方式密文/密钥不匹配）抛业务错误并带人工处理指引与字段键，不做原样透传
     */
    @Test
    void decryptFailureThrowsBusinessError() {
        var plainFailure = assertThrows(ArgumentException.class, () -> tokenDecrypt("plain-text"));
        assertTrue(plainFailure.getMessage().contains("请人工处理"), "报错须带人工处理指引：" + plainFailure.getMessage());
        assertTrue(plainFailure.getMessage().contains("加密字段[test]"), "报错须含字段键：" + plainFailure.getMessage());
        assertThrows(ArgumentException.class, () -> tokenDecrypt("你好呀"), "存量明文");
        assertThrows(ArgumentException.class, () -> tokenDecrypt("A".repeat(24)), "旧算法 24 字符密文（长度 ≡0 mod 6）");
        Map<String, Object> row = new HashMap<>();
        row.put("secret", "存量明文");
        assertThrows(ArgumentException.class,
                () -> FieldEncryptor.decryptRow(CIPHER, null, null, List.of(field("secret", "TOKEN")), row), "行级解密同样按字段报错");
        //AES 侧：Token 密文（含 '-' 无法 base64 解码）与密钥不匹配均报错
        var staleTokenCipher = tokenEncrypt("机密内容");
        var crossModeFailure = assertThrows(ArgumentException.class,
                () -> FieldEncryptor.decryptValue(CIPHER, AES_PWD, false, EncryptType.AES, "aesField", staleTokenCipher),
                "Token 密文按 AES 解");
        assertTrue(crossModeFailure.getMessage().contains("请人工处理"));
        assertTrue(crossModeFailure.getMessage().contains("加密字段[aesField]"), "报错须含字段键：" + crossModeFailure.getMessage());
        var gcmCipher = FieldEncryptor.encryptValue(null, AES_PWD, true, EncryptType.AES, "aesField", "机密内容");
        assertThrows(ArgumentException.class,
                () -> FieldEncryptor.decryptValue(null, WRONG_PWD, true, EncryptType.AES, "aesField", gcmCipher),
                "密钥不匹配（GCM 认证标签校验必失败）");
    }

}
