package com.localrag.support;

import com.localrag.client.ProcessedChunk;
import com.localrag.client.ProcessedDocumentResponse;
import com.localrag.util.EmbeddingCodec;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * 测试用的 Python 响应构造工具：生成合法/非法的处理结果 JSON 与 DTO。
 */
public final class PythonFixtures {

    private PythonFixtures() {
    }

    /** 512 维、L2 归一化、小端序的合法 Embedding 的 Base64。 */
    public static String base64Embedding() {
        float[] vector = new float[EmbeddingCodec.DIMENSION];
        float value = (float) (1.0 / Math.sqrt(EmbeddingCodec.DIMENSION));
        for (int i = 0; i < vector.length; i++) {
            vector[i] = value;
        }
        return Base64.getEncoder().encodeToString(EmbeddingCodec.encode(vector));
    }

    public static ProcessedChunk chunk(String documentId, int index) {
        String content = "第" + index + "块测试内容";
        return new ProcessedChunk(
                documentId + ":" + String.format("%05d", index),
                documentId,
                index,
                content,
                "sample.txt",
                "txt",
                1,
                0,
                content.length(),
                Map.of(),
                base64Embedding());
    }

    public static ProcessedDocumentResponse processedDocument(String documentId, int count) {
        List<ProcessedChunk> chunks = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            chunks.add(chunk(documentId, i));
        }
        return new ProcessedDocumentResponse(documentId, 1, List.of(), chunks);
    }

    /** 构造 Python /internal/documents/process 的成功响应 JSON。 */
    public static String documentJson(String documentId, int count) {
        StringBuilder builder = new StringBuilder();
        builder.append("{\"document_id\":\"").append(documentId)
                .append("\",\"page_count\":1,\"warnings\":[],\"chunks\":[");
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                builder.append(',');
            }
            ProcessedChunk chunk = chunk(documentId, i);
            builder.append("{\"chunk_id\":\"").append(chunk.chunkId())
                    .append("\",\"document_id\":\"").append(documentId)
                    .append("\",\"chunk_index\":").append(i)
                    .append(",\"text\":\"").append(chunk.text())
                    .append("\",\"source_file\":\"sample.txt\",\"source_type\":\"txt\"")
                    .append(",\"page_number\":1,\"start_offset\":0,\"end_offset\":")
                    .append(chunk.text().length())
                    .append(",\"metadata\":{},\"embedding_base64\":\"")
                    .append(base64Embedding()).append("\"}");
        }
        builder.append("]}");
        return builder.toString();
    }

    /** 构造 Embedding 长度非法（1024 字节）的响应 JSON。 */
    public static String documentJsonWithBadEmbedding(String documentId) {
        return documentJsonWithEmbedding(documentId, Base64.getEncoder()
                .encodeToString(new byte[1024]));
    }

    /** 构造 chunk_id 前缀错误的响应 JSON。 */
    public static String documentJsonWithBadChunkId(String documentId) {
        return "{\"document_id\":\"" + documentId + "\",\"page_count\":1,\"warnings\":[],\"chunks\":["
                + "{\"chunk_id\":\"other:00000\",\"document_id\":\"" + documentId + "\","
                + "\"chunk_index\":0,\"text\":\"x\",\"source_file\":\"sample.txt\","
                + "\"source_type\":\"txt\",\"page_number\":1,\"start_offset\":0,"
                + "\"end_offset\":1,\"metadata\":{},\"embedding_base64\":\""
                + base64Embedding() + "\"}]}";
    }

    private static String documentJsonWithEmbedding(String documentId, String embeddingBase64) {
        return "{\"document_id\":\"" + documentId + "\",\"page_count\":1,\"warnings\":[],\"chunks\":["
                + "{\"chunk_id\":\"" + documentId + ":00000\",\"document_id\":\"" + documentId + "\","
                + "\"chunk_index\":0,\"text\":\"x\",\"source_file\":\"sample.txt\","
                + "\"source_type\":\"txt\",\"page_number\":1,\"start_offset\":0,"
                + "\"end_offset\":1,\"metadata\":{},\"embedding_base64\":\""
                + embeddingBase64 + "\"}]}";
    }

    /** 构造 /internal/index/documents 的成功响应 JSON。 */
    public static String indexResponseJson() {
        return "{\"document_id\":\"x\",\"chunk_count\":1,\"index\":{\"document_count\":1,"
                + "\"chunk_count\":1,\"faiss_ready\":true,\"bm25_ready\":true,"
                + "\"index_built\":true,\"embedding_loaded\":true}}";
    }

    /**
     * 构造 /internal/index/status 的响应 JSON（字段与 Python index_status() 一致）。
     *
     * <p>Python 的 faiss_ready / bm25_ready 由 chunk_count &gt; 0 推断。</p>
     */
    public static String indexStatusJson(int documentCount, int chunkCount,
                                         boolean indexBuilt, boolean embeddingLoaded) {
        boolean ready = chunkCount > 0;
        return "{\"document_count\":" + documentCount
                + ",\"chunk_count\":" + chunkCount
                + ",\"faiss_ready\":" + ready
                + ",\"bm25_ready\":" + ready
                + ",\"index_built\":" + indexBuilt
                + ",\"embedding_loaded\":" + embeddingLoaded + "}";
    }

    /** 512 维、L2 归一化、小端序 embedding 的原始字节（2048 字节）。 */
    public static byte[] embeddingBytes() {
        return Base64.getDecoder().decode(base64Embedding());
    }

    /**
     * 构造 /internal/index/rebuild 的成功响应 JSON（字段与 Python 实际返回一致）。
     *
     * <p>Python 返回 {"document_count": n, "chunk_count": m, "index": index_status()}，
     * 其中 faiss_ready / bm25_ready 在 chunk_count &gt; 0 时为 true。</p>
     */
    public static String rebuildResponseJson(int documentCount, int chunkCount) {
        boolean ready = chunkCount > 0;
        return "{\"document_count\":" + documentCount + ",\"chunk_count\":" + chunkCount
                + ",\"index\":{\"document_count\":" + documentCount
                + ",\"chunk_count\":" + chunkCount
                + ",\"faiss_ready\":" + ready
                + ",\"bm25_ready\":" + ready
                + ",\"index_built\":true,\"embedding_loaded\":true}}";
    }
}
