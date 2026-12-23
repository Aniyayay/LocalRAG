package com.localrag.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Python 内部 AI 服务 {@code GET /internal/health} 的响应 DTO。
 *
 * <p>字段与真实响应一一对应（2026-12-07 实际抓取验证）：
 * status / service{name,version} / embedding{model,loaded,error} /
 * index{document_count,chunk_count,faiss_ready,bm25_ready} /
 * ollama{reachable,version,error}。error 字段可为 null（正常时）。</p>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record InternalHealthResponse(
        String status,
        ServiceInfo service,
        EmbeddingInfo embedding,
        IndexInfo index,
        OllamaInfo ollama
) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ServiceInfo(String name, String version) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record EmbeddingInfo(
            String model,
            Boolean loaded,
            String error
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record IndexInfo(
            @JsonProperty("document_count") Integer documentCount,
            @JsonProperty("chunk_count") Integer chunkCount,
            @JsonProperty("faiss_ready") Boolean faissReady,
            @JsonProperty("bm25_ready") Boolean bm25Ready
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OllamaInfo(
            Boolean reachable,
            String version,
            String error
    ) {
    }
}
