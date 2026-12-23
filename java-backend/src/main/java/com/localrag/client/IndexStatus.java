package com.localrag.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Python 内部服务返回的索引状态。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record IndexStatus(
        @JsonProperty("document_count") Integer documentCount,
        @JsonProperty("chunk_count") Integer chunkCount,
        @JsonProperty("faiss_ready") Boolean faissReady,
        @JsonProperty("bm25_ready") Boolean bm25Ready,
        @JsonProperty("index_built") Boolean indexBuilt,
        @JsonProperty("embedding_loaded") Boolean embeddingLoaded
) {
}
