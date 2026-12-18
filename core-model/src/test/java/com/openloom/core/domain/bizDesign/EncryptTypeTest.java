package com.openloom.core.domain.bizDesign;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 字段加密方式枚举测试：容错解析、入参严格校验与加密判定。
 *
 * <p>钉住口径：{@link EncryptType#from} 对 null/未知值回退 NONE 不报错（读取侧容错）、
 * {@link EncryptType#isKnown} 仅放行三态名称（设计侧入参拦截非法值，防止未知值落库）。</p>
 */
class EncryptTypeTest {

    /**
     * from 容错：null/空串/未知值/大小写变体一律回退 NONE，三态名称精确命中
     */
    @Test
    void fromFallsBackToNoneForUnknownValues() {
        assertEquals(EncryptType.NONE, EncryptType.from(null));
        assertEquals(EncryptType.NONE, EncryptType.from(""));
        assertEquals(EncryptType.NONE, EncryptType.from("FOO"));
        assertEquals(EncryptType.NONE, EncryptType.from("aes"), "大小写敏感：小写不命中");
        assertEquals(EncryptType.NONE, EncryptType.from("none"), "大小写敏感：小写不命中");
        assertEquals(EncryptType.NONE, EncryptType.from("NONE"));
        assertEquals(EncryptType.AES, EncryptType.from("AES"));
        assertEquals(EncryptType.TOKEN, EncryptType.from("TOKEN"));
    }

    /**
     * 枚举名往返：三态名称必须能与 from 互逆（防枚举改名漂移）
     */
    @Test
    void enumNamesRoundTrip() {
        for (var type : EncryptType.values()) {
            assertEquals(type, EncryptType.from(type.name()), "枚举名必须可被 from 解析：" + type);
        }
    }

    /**
     * isKnown：null 视为未传合法，三态名称合法；空串、大小写变体与未知值非法
     */
    @Test
    void isKnownAcceptsOnlyExactNames() {
        assertTrue(EncryptType.isKnown(null), "null 视为未传");
        assertTrue(EncryptType.isKnown("NONE"));
        assertTrue(EncryptType.isKnown("AES"));
        assertTrue(EncryptType.isKnown("TOKEN"));
        assertFalse(EncryptType.isKnown(""), "空串非法（与 from 的 NONE 回退区分）");
        assertFalse(EncryptType.isKnown("FOO"));
        assertFalse(EncryptType.isKnown("aes"), "大小写敏感");
    }

    /**
     * encrypted 判定：仅 NONE 为 false
     */
    @Test
    void encryptedFlag() {
        assertFalse(EncryptType.NONE.encrypted());
        assertTrue(EncryptType.AES.encrypted());
        assertTrue(EncryptType.TOKEN.encrypted());
    }
}
