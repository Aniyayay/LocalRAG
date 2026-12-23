package com.localrag.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Python /internal/documents/process 响应。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ProcessedDocumentResponse(
        @JsonProperty("document_id") String documentId,
        @JsonProperty("page_count") Integer pageCount,
        List<String> warnings,
        List<ProcessedChunk> chunks
) {
}
