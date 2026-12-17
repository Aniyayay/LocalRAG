package com.localrag.client;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Map;

/**
 * 全量索引重建请求中的单条 Chunk 载荷。
 *
 * <p>字段与 Python 侧 {@code backend.internal_api.schemas.ChunkPayload} 严格一一对应
 * （Python 使用 {@code extra="ignore"}，但本类仍只声明契约内字段，避免多余字段进入请求体）：
 * {@code chunk_id / chunk_index / text / source_file / source_type / page_number /
 * start_offset / end_offset / metadata / embedding_base64}。</p>
 *
 * <p>与 {@link ProcessedChunk} 的差别：不携带 {@code document_id}（该字段属于文档层级），
 * 用于把 SQLite 中的 chunks 行转换为 Python rebuild 接口要求的形状。</p>
 *
 * @param chunkId         Chunk 唯一 ID，约定为 {@code <document_id>:<5 位序号>}
 * @param chunkIndex      文档内 Chunk 序号（从 0 开始）
 * @param text            Chunk 文本内容（原样传输，不做裁剪或规范化）
 * @param sourceFile      来源文件名
 * @param sourceType      来源类型（pdf/docx/txt）
 * @param pageNumber      页码（PDF 物理页；DOCX/TXT 为 1）
 * @param startOffset     全局规范化文本中的起始字符偏移
 * @param endOffset       全局规范化文本中的结束字符偏移
 * @param metadata        Chunk 元数据（可为 null）
 * @param embeddingBase64 512 维 float32 小端向量的标准 Base64 编码（2048 字节 → Base64 字符串）
 */
public record RebuildChunk(
        @JsonProperty("chunk_id") String chunkId,
        @JsonProperty("chunk_index") Integer chunkIndex,
        @JsonProperty("text") String text,
        @JsonProperty("source_file") String sourceFile,
        @JsonProperty("source_type") String sourceType,
        @JsonProperty("page_number") Integer pageNumber,
        @JsonProperty("start_offset") Integer startOffset,
        @JsonProperty("end_offset") Integer endOffset,
        @JsonProperty("metadata") Map<String, Object> metadata,
        @JsonProperty("embedding_base64") String embeddingBase64
) {
}
