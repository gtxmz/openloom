package com.openloom.core.utils;

import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 向量编解码与余弦相似度的防漂移钉子。
 * <p>存储契约：向量以 float32 小端字节序列的 base64 字符串落库（关系库为权威数据、索引快照可由库重建），
 * 本测试钉住编码字节序与往返无损，防止字节序或精度口径漂移导致存量向量读偏。</p>
 */
class VectorCodecTest {

    /**
     * 往返无损：包含负数、极值与负零的向量编解码后逐位一致（float32 无精度损失）
     */
    @Test
    void roundTripKeepsEveryFloat() {
        float[] vector = {0.0f, -0.0f, 1.5f, -2.25f, 1.0e-8f, -1.0e-8f, Float.MAX_VALUE, Float.MIN_VALUE, 123456.789f};
        var decoded = VectorCodec.decode(VectorCodec.encode(vector));
        assertArrayEquals(vector, decoded);
    }

    /**
     * 字节序契约：1.0f 编码为小端字节 00 00 80 3F 的 base64（AACAPw==），保证跨实例跨版本一致
     */
    @Test
    void encodingIsLittleEndianFloat32() {
        assertEquals("AACAPw==", VectorCodec.encode(new float[]{1.0f}));
        var decoded = VectorCodec.decode(Base64.getEncoder().encodeToString(new byte[]{0x00, 0x00, (byte) 0x80, 0x3F}));
        assertEquals(1.0f, decoded[0]);
    }

    /**
     * 空值处理：null 向量编码返回 null，null 或空串解码返回 null
     */
    @Test
    void nullAndEmptyHandling() {
        assertNull(VectorCodec.encode(null));
        assertNull(VectorCodec.decode(null));
        assertNull(VectorCodec.decode(""));
    }

    /**
     * 余弦相似度语义：平行=1、正交=0、反向=-1；零向量、长度不等、空值均返回0
     */
    @Test
    void cosineSemantics() {
        assertEquals(1.0, VectorCodec.cosine(new float[]{1, 2, 3}, new float[]{2, 4, 6}), 1e-9);
        assertEquals(0.0, VectorCodec.cosine(new float[]{1, 0}, new float[]{0, 1}), 1e-9);
        assertEquals(-1.0, VectorCodec.cosine(new float[]{1, 0}, new float[]{-1, 0}), 1e-9);
        assertEquals(0.0, VectorCodec.cosine(new float[]{0, 0}, new float[]{1, 1}), 1e-9);
        assertEquals(0.0, VectorCodec.cosine(new float[]{1}, new float[]{1, 2}), 1e-9);
        assertEquals(0.0, VectorCodec.cosine(null, new float[]{1}), 1e-9);
    }
}
