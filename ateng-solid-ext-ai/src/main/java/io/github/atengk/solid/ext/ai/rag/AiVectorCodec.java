package io.github.atengk.solid.ext.ai.rag;

import org.springframework.util.StringUtils;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Base64;

/**
 * 小端 {@code float32[]} 向量载荷与 Base64 编解码、余弦相似度计算及 Token 快速估算工具。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public final class AiVectorCodec {

    private AiVectorCodec() {
    }

    /**
     * 将单精度浮点向量按小端字节序编码为 Base64 字符串，供 {@code ext_ai_kb_chunk.embedding_vector_b64} 持久化。
     *
     * @param vector 原始浮点向量
     * @return Base64 编码串；空向量返回 {@code null}
     */
    public static String encodeFloat32Base64(float[] vector) {
        if (vector == null || vector.length == 0) {
            return null;
        }
        ByteBuffer buffer = ByteBuffer.allocate(vector.length * Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        for (float v : vector) {
            buffer.putFloat(v);
        }
        return Base64.getEncoder().encodeToString(buffer.array());
    }

    /**
     * 将 Base64 字符串按小端字节序解码为 {@code float32[]} 向量数组。
     *
     * @param base64 Base64 编码载荷
     * @return 浮点向量数组；输入为空返回长度为 0 的数组
     */
    public static float[] decodeFloat32Base64(String base64) {
        if (!StringUtils.hasText(base64)) {
            return new float[0];
        }
        byte[] bytes = Base64.getDecoder().decode(base64.trim());
        if (bytes.length == 0 || (bytes.length % Float.BYTES) != 0) {
            throw new IllegalArgumentException("非法 float32 Base64 向量字节长度: " + bytes.length);
        }
        int dim = bytes.length / Float.BYTES;
        float[] vector = new float[dim];
        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < dim; i++) {
            vector[i] = buffer.getFloat();
        }
        return vector;
    }

    /**
     * 计算两个等维向量的余弦相似度（夹紧至 {@code [0.0, 1.0]}，维度不匹配或零向量返回 {@code 0.0}）。
     *
     * @param a 查询向量
     * @param b 候选切片向量
     * @return 余弦相似度
     */
    public static double cosineSimilarity(float[] a, float[] b) {
        if (a == null || b == null || a.length == 0 || a.length != b.length) {
            return 0.0d;
        }
        double dot = 0.0d;
        double normA = 0.0d;
        double normB = 0.0d;
        for (int i = 0; i < a.length; i++) {
            double va = a[i];
            double vb = b[i];
            dot += va * vb;
            normA += va * va;
            normB += vb * vb;
        }
        if (normA <= 0.0d || normB <= 0.0d) {
            return 0.0d;
        }
        double cos = dot / (Math.sqrt(normA) * Math.sqrt(normB));
        if (Double.isNaN(cos) || Double.isInfinite(cos)) {
            return 0.0d;
        }
        return Math.max(0.0d, Math.min(1.0d, cos));
    }

    /**
     * 基于中英文字符密度快速估算文本 Token 数（供切片展示与上下文预算参照）。
     *
     * @param content 文本内容
     * @return 估算 Token 数
     */
    public static int estimateTokens(String content) {
        if (!StringUtils.hasText(content)) {
            return 0;
        }
        int cjkCount = 0;
        int otherCount = 0;
        for (int i = 0; i < content.length(); i++) {
            char ch = content.charAt(i);
            if (Character.isWhitespace(ch)) {
                continue;
            }
            if (ch >= 0x4E00 && ch <= 0x9FFF) {
                cjkCount++;
            } else {
                otherCount++;
            }
        }
        int estimated = cjkCount + (otherCount + 3) / 4;
        return Math.max(1, estimated);
    }
}
