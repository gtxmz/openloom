package com.openloom.core.utils;

import cn.hutool.core.codec.Base32;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 登录令牌（TOTP）工具类测试。
 *
 * <p>动态码算法本身委托hutool实现，这里用RFC 6238附录B的官方测试向量钉住
 * 「HmacSHA1/6位/30秒步长」这一组参数确实按标准实现——一旦参数被改动（如换算法、改位数），向量立即失败。</p>
 */
class TotpUtilsTest {
    /**
     * RFC 6238附录B的种子：ASCII字符串"12345678901234567890"的Base32编码
     */
    private static final String RFC_SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";

    @Test
    void matchesRfc6238Vectors() {
        //RFC 6238附录B（SHA1）6位动态码向量
        assertEquals("287082", TotpUtils.generate(RFC_SECRET, Instant.ofEpochSecond(59L)));
        assertEquals("081804", TotpUtils.generate(RFC_SECRET, Instant.ofEpochSecond(1111111109L)));
        assertEquals("050471", TotpUtils.generate(RFC_SECRET, Instant.ofEpochSecond(1111111111L)));
        assertEquals("005924", TotpUtils.generate(RFC_SECRET, Instant.ofEpochSecond(1234567890L)));
        assertEquals("279037", TotpUtils.generate(RFC_SECRET, Instant.ofEpochSecond(2000000000L)));
        assertEquals("353130", TotpUtils.generate(RFC_SECRET, Instant.ofEpochSecond(20000000000L)));
    }

    @Test
    void verifyAcceptsCodeWithinOneStepSkewOnly() {
        //t=60处于步长索引2，其±1窗口覆盖步长1~3：t=59（步长1）的码应通过
        assertTrue(TotpUtils.verify(RFC_SECRET, "287082", Instant.ofEpochSecond(60L)));
        //t=90处于步长索引3，窗口覆盖2~4：步长1的码已超出一个步长，必须拒绝
        assertFalse(TotpUtils.verify(RFC_SECRET, "287082", Instant.ofEpochSecond(90L)));
    }

    @Test
    void verifyRejectsMalformedInput() {
        Instant time = Instant.ofEpochSecond(59L);
        assertFalse(TotpUtils.verify(RFC_SECRET, null, time));
        assertFalse(TotpUtils.verify(RFC_SECRET, "28708a", time));
        assertFalse(TotpUtils.verify(RFC_SECRET, "28708", time));
        assertFalse(TotpUtils.verify(null, "287082", time));
        assertFalse(TotpUtils.verify("", "287082", time));
    }

    @Test
    void generateSecretDecodesTo20ByteSeed() {
        String secret = TotpUtils.generateSecret();
        //Base32（RFC 4648）字母表，解码后为20字节（160位）随机种子
        assertTrue(secret.matches("[A-Z2-7]+"), "secret: " + secret);
        assertEquals(20, Base32.decode(secret).length);
    }

    @Test
    void buildOtpAuthUriFollowsKeyUriFormat() {
        assertEquals(
                "otpauth://totp/Openloom%20Web:admin?secret=" + RFC_SECRET
                        + "&issuer=Openloom%20Web&algorithm=SHA1&digits=6&period=30",
                TotpUtils.buildOtpAuthUri("Openloom Web", "admin", RFC_SECRET));
    }
}
