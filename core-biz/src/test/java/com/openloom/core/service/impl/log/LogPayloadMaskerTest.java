package com.openloom.core.service.impl.log;

import com.openloom.core.utils.LogPayloadMasker;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 日志查询脱敏规则回归测试。
 */
class LogPayloadMaskerTest {

    @Test
    void sensitiveHeaderIsMaskedEntirely() {
        var masked = LogPayloadMasker.maskHeaders(Map.of(
                "X-Access-Token", List.of("abc123"),
                "Cookie", List.of("SESSION=xyz"),
                "Content-Type", List.of("application/json")));
        assertEquals(List.of(LogPayloadMasker.MASK), masked.get("X-Access-Token"));
        assertEquals(List.of(LogPayloadMasker.MASK), masked.get("Cookie"));
        assertEquals(List.of("application/json"), masked.get("Content-Type"));
    }

    @Test
    void nonSensitiveHeaderKept() {
        assertFalse(LogPayloadMasker.isSensitiveName("User-Agent"));
        assertTrue(LogPayloadMasker.isSensitiveName("X-Api-Key"));
        assertTrue(LogPayloadMasker.isSensitiveName("Authorization"));
        assertTrue(LogPayloadMasker.isSensitiveName("proxyPassword".toLowerCase()));
    }

    @Test
    void jsonBodyCredentialsMasked() {
        var text = "{\"account\":\"zhang\",\"password\":\"p@ss\",\"apiKey\":\"k-123\",\"nested\":{\"refreshToken\":\"r1\"}}";
        var masked = LogPayloadMasker.maskText(text);
        assertTrue(masked.contains("\"password\":\"***\""));
        assertTrue(masked.contains("\"apiKey\":\"***\""));
        assertTrue(masked.contains("\"refreshToken\":\"***\""));
        assertTrue(masked.contains("\"account\":\"zhang\""));
    }

    @Test
    void queryStringAndFormCredentialsMasked() {
        var text = "a=1&access_token=abc&name=x&password=p1&flag=true";
        assertEquals("a=1&access_token=***&name=x&password=***&flag=true", LogPayloadMasker.maskText(text));
    }

    @Test
    void nullAndEmptyKept() {
        assertNull(LogPayloadMasker.maskText(null));
        assertEquals("", LogPayloadMasker.maskText(""));
        assertNull(LogPayloadMasker.maskHeaders(null));
    }
}
