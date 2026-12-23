package com.localrag.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Python /internal/index/documents（upsert）响应。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record IndexDocumentResponse(
        @JsonProperty("document_id") String documentId,
        @JsonProperty("chunk_count") Integer chunkCount,
        IndexStatus index
) {
}
