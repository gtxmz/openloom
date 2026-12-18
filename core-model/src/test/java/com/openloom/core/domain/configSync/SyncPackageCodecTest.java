package com.openloom.core.domain.configSync;

import com.openloom.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 同步包编解码回归测试：正常解压与解压上限防护。
 */
class SyncPackageCodecTest {

    @Test
    void gzipPayloadDecoded() {
        var bytes = gzip("{\"a\":1}".getBytes(StandardCharsets.UTF_8));
        Map<?, ?> payload = SyncPackageCodec.readPayload(bytes, Map.class);
        assertEquals(1, ((Number) payload.get("a")).intValue());
    }

    @Test
    void plainJsonReturnedAsIs() {
        Map<?, ?> payload = SyncPackageCodec.readPayload("{\"b\":2}".getBytes(StandardCharsets.UTF_8), Map.class);
        assertEquals(2, ((Number) payload.get("b")).intValue());
    }

    @Test
    void oversizeGzipRejected() {
        // 全零数据压缩比极高，解压量远超上限，用于验证解压长度防护
        var bytes = gzip(new byte[33 * 1024 * 1024]);
        assertTrue(bytes.length < 1024 * 1024);
        var ex = assertThrows(BusinessException.class, () -> SyncPackageCodec.readPayload(bytes, Map.class));
        assertTrue(ex.getMessage().contains("上限"));
    }

    private static byte[] gzip(byte[] raw) {
        try (var out = new ByteArrayOutputStream();
             var gzip = new GZIPOutputStream(out)) {
            gzip.write(raw);
            gzip.finish();
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
