package com.localrag.util;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * BGE Embedding 的数据库编码/解码工具。
 *
 * <p>约定：512 维、float32、小端序（Little Endian），每个向量固定 2048 字节。
 * 只做字节级转换与合法性校验，不修改数值、不重新归一化。</p>
 */
public final class EmbeddingCodec {

    /** BGE-small-zh-v1.5 的向量维度。 */
    public static final int DIMENSION = 512;
    /** 每个 float32 占 4 字节。 */
    public static final int BYTES_PER_FLOAT = Float.BYTES;
    /** 单个向量编码后的固定字节长度：512 × 4 = 2048。 */
    public static final int BYTE_LENGTH = DIMENSION * BYTES_PER_FLOAT;

    private EmbeddingCodec() {
    }

    /**
     * 把 512 维 float32 向量编码为 2048 字节小端 BLOB。
     *
     * @throws IllegalArgumentException 向量为 null、维度不是 512，或包含 NaN/Infinity
     */
    public static byte[] encode(float[] vector) {
        if (vector == null) {
            throw new IllegalArgumentException("embedding 不能为 null");
        }
        if (vector.length != DIMENSION) {
            throw new IllegalArgumentException(
                    "embedding 维度必须为 " + DIMENSION + "，实际为 " + vector.length);
        }
        ByteBuffer buffer = ByteBuffer.allocate(BYTE_LENGTH).order(ByteOrder.LITTLE_ENDIAN);
        for (float value : vector) {
            if (!Float.isFinite(value)) {
                throw new IllegalArgumentException("embedding 包含非有限数值（NaN/Infinity）");
            }
            buffer.putFloat(value);
        }
        return buffer.array();
    }

    /**
     * 把 2048 字节小端 BLOB 解码为 512 维 float32 向量。
     *
     * @throws IllegalArgumentException BLOB 为 null、长度不是 2048，或解码出的数值非有限
     */
    public static float[] decode(byte[] blob) {
        if (blob == null) {
            throw new IllegalArgumentException("embedding BLOB 不能为 null");
        }
        if (blob.length != BYTE_LENGTH) {
            throw new IllegalArgumentException(
                    "embedding BLOB 长度必须为 " + BYTE_LENGTH + " 字节，实际为 " + blob.length);
        }
        ByteBuffer buffer = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN);
        float[] vector = new float[DIMENSION];
        for (int i = 0; i < DIMENSION; i++) {
            vector[i] = buffer.getFloat();
        }
        for (float value : vector) {
            if (!Float.isFinite(value)) {
                throw new IllegalArgumentException("embedding 包含非有限数值（NaN/Infinity）");
            }
        }
        return vector;
    }
}
