package com.localrag.model;

/**
 * chunks 表记录：文本块及来源信息。
 *
 * <p>embedding 为 BGE Embedding 的原始字节（512 维 float32 小端，2048 字节），
 * 编码/解码逻辑见 {@link com.localrag.util.EmbeddingCodec}；数据库层不重新计算或归一化向量。</p>
 */
public record ChunkRecord(
        String id,
        String documentId,
        int chunkIndex,
        String content,
        String sourceFile,
        String sourceType,
        int pageNumber,
        int startOffset,
        int endOffset,
        String metadata,
        byte[] embedding,
        String createdAt
) {
}
