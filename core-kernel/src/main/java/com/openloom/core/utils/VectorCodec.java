package com.openloom.core.utils;

import com.openloom.common.utils.StringUtils;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Base64;

/**
 * 向量编解码工具
 * 向量以 float32 小端字节序列的 base64 字符串存储于关系库
 */
public class VectorCodec {
    private VectorCodec() {
    }

    /**
     * 将向量编码为base64字符串（float32小端）
     *
     * @param vector 向量
     * @return base64字符串，入参为null时返回null
     */
    public static String encode(float[] vector) {
        if (vector == null) {
            return null;
        }
        var buffer = ByteBuffer.allocate(vector.length * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        for (var value : vector) {
            buffer.putFloat(value);
        }
        return Base64.getEncoder().encodeToString(buffer.array());
    }

    /**
     * 将base64字符串解码为向量（float32小端）
     *
     * @param base64 base64字符串
     * @return 向量，入参为空时返回null
     */
    public static float[] decode(String base64) {
        if (StringUtils.isEmpty(base64)) {
            return null;
        }
        var bytes = Base64.getDecoder().decode(base64);
        var buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        var vector = new float[bytes.length / Float.BYTES];
        for (var i = 0; i < vector.length; i++) {
            vector[i] = buffer.getFloat();
        }
        return vector;
    }

    /**
     * 计算两个向量的余弦相似度
     *
     * @param a 向量a
     * @param b 向量b
     * @return 余弦相似度（-1~1），任一向量为零向量时返回0
     */
    public static double cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length) {
            return 0;
        }
        double dot = 0;
        double normA = 0;
        double normB = 0;
        for (var i = 0; i < a.length; i++) {
            dot += (double) a[i] * b[i];
            normA += (double) a[i] * a[i];
            normB += (double) b[i] * b[i];
        }
        if (normA == 0 || normB == 0) {
            return 0;
        }
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }
}
