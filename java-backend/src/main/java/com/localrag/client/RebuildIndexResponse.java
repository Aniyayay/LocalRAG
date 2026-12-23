package com.localrag.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Python {@code POST /internal/index/rebuild} 的响应体。
 *
 * <p>对应 Python {@code app.py} 中 rebuild 路由的返回结构：
 * {@code {"document_count": n, "chunk_count": m, "index": {...index_status...}}}。
 * 其中 {@code index} 与 {@code GET /internal/index/status} 的结构一致，
 * 因此复用 {@link IndexStatus}。</p>
 *
 * @param documentCount 本次重建后索引中的文档数
 * @param chunkCount    本次重建后索引中的 Chunk 总数
 * @param index         重建完成后的索引状态快照
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RebuildIndexResponse(
        @JsonProperty("document_count") Integer documentCount,
        @JsonProperty("chunk_count") Integer chunkCount,
        IndexStatus index
) {
}
