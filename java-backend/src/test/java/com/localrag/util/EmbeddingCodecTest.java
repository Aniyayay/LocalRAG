package com.localrag.util;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Embedding BLOB 编解码测试：长度、字节序、数值一致性与非法输入拒绝。
 */
class EmbeddingCodecTest {

    private static float[] sampleVector() {
        float[] vector = new float[EmbeddingCodec.DIMENSION];
        for (int i = 0; i < vector.length; i++) {
            vector[i] = (i + 1) / 1024.0f;
        }
        return vector;
    }

    @Test
    void encodeProduces2048BytesAsLittleEndianFloat32() {
        float[] vector = new float[EmbeddingCodec.DIMENSION];
        vector[0] = 1.0f;
        vector[1] = -0.5f;

        byte[] blob = EmbeddingCodec.encode(vector);

        assertEquals(EmbeddingCodec.BYTE_LENGTH, blob.length);
        assertEquals(2048, blob.length);
        // 1.0f 的小端字节序：00 00 80 3F
        assertArrayEquals(new byte[]{0x00, 0x00, (byte) 0x80, 0x3F},
                new byte[]{blob[0], blob[1], blob[2], blob[3]});
        // -0.5f 的小端字节序：00 00 00 BF
        assertArrayEquals(new byte[]{0x00, 0x00, 0x00, (byte) 0xBF},
                new byte[]{blob[4], blob[5], blob[6], blob[7]});
    }

    @Test
    void roundTripPreservesValues() {
        float[] vector = sampleVector();
        float[] decoded = EmbeddingCodec.decode(EmbeddingCodec.encode(vector));
        assertArrayEquals(vector, decoded, 0.0f);
    }

    @Test
    void encodeRejectsWrongDimensionOrNull() {
        assertThrows(IllegalArgumentException.class, () -> EmbeddingCodec.encode(null));
        assertThrows(IllegalArgumentException.class,
                () -> EmbeddingCodec.encode(new float[EmbeddingCodec.DIMENSION - 1]));
        assertThrows(IllegalArgumentException.class,
                () -> EmbeddingCodec.encode(new float[EmbeddingCodec.DIMENSION + 1]));
    }

    @Test
    void encodeRejectsNonFiniteValues() {
        float[] vector = new float[EmbeddingCodec.DIMENSION];
        vector[100] = Float.NaN;
        assertThrows(IllegalArgumentException.class, () -> EmbeddingCodec.encode(vector));

        vector[100] = Float.POSITIVE_INFINITY;
        assertThrows(IllegalArgumentException.class, () -> EmbeddingCodec.encode(vector));

        vector[100] = Float.NEGATIVE_INFINITY;
        assertThrows(IllegalArgumentException.class, () -> EmbeddingCodec.encode(vector));
    }

    @Test
    void decodeRejectsWrongLengthOrNull() {
        assertThrows(IllegalArgumentException.class, () -> EmbeddingCodec.decode(null));
        assertThrows(IllegalArgumentException.class,
                () -> EmbeddingCodec.decode(new byte[EmbeddingCodec.BYTE_LENGTH - 1]));
        assertThrows(IllegalArgumentException.class,
                () -> EmbeddingCodec.decode(new byte[EmbeddingCodec.BYTE_LENGTH + 1]));
    }

    @Test
    void decodeRejectsNonFiniteBle() {
        byte[] blob = new byte[EmbeddingCodec.BYTE_LENGTH];
        // 第一个 float 写入小端 NaN（0x7FC00000 的小端字节序）
        ByteBuffer buffer = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN);
        buffer.putFloat(0, Float.NaN);

        assertThrows(IllegalArgumentException.class, () -> EmbeddingCodec.decode(blob));
    }
}
