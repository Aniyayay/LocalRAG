package com.localrag.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Map;

/**
 * Python /internal/documents/process 返回的单条 Chunk。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ProcessedChunk(
        @JsonProperty("chunk_id") String chunkId,
        @JsonProperty("document_id") String documentId,
        @JsonProperty("chunk_index") Integer chunkIndex,
        String text,
        @JsonProperty("source_file") String sourceFile,
        @JsonProperty("source_type") String sourceType,
        @JsonProperty("page_number") Integer pageNumber,
        @JsonProperty("start_offset") Integer startOffset,
        @JsonProperty("end_offset") Integer endOffset,
        Map<String, Object> metadata,
        @JsonProperty("embedding_base64") String embeddingBase64
) {
}
