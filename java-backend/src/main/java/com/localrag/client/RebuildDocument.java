package com.localrag.client;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * 全量索引重建请求中的单个文档。
 *
 * <p>与 Python 侧 {@code IndexDocumentRequest} 对应：{@code document_id} + {@code chunks}。
 * Python 对文档层级使用 {@code extra="forbid"}，因此本类不得携带任何额外字段。</p>
 *
 * @param documentId 文档 ID（documents.id）
 * @param chunks     该文档的全部 Chunk（按 chunk_index 升序）
 */
public record RebuildDocument(
        @JsonProperty("document_id") String documentId,
        @JsonProperty("chunks") List<RebuildChunk> chunks
) {
}
