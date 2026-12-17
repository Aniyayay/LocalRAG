package com.localrag.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.localrag.client.RebuildChunk;
import com.localrag.client.RebuildDocument;
import com.localrag.client.RebuildIndexRequest;
import com.localrag.model.ChunkRecord;
import com.localrag.model.DocumentRecord;
import com.localrag.model.DocumentStatus;
import com.localrag.repository.ChunkRepository;
import com.localrag.repository.DocumentRepository;
import com.localrag.service.exception.IndexRebuildDataException;
import com.localrag.util.EmbeddingCodec;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 把 SQLite 中的 READY 文档与 Chunk 数据组装成 Python 全量索引重建请求。
 *
 * <p>职责边界：
 * <ul>
 *   <li>只从 {@code status=READY} 的文档导出数据（FAILED / DELETING / PENDING / ACTIVE
 *       一律不进入请求，避免把已删除或未完成的文档灌回索引）；</li>
 *   <li>Embedding 只做"字节 → Base64"的格式转换，不重新计算、不归一化、不改精度；</li>
 *   <li>数据不满足契约时抛 {@link IndexRebuildDataException}，不做静默跳过或修补。</li>
 * </ul>
 *
 * <p>本类只负责组装，不发起 HTTP 调用、不持有恢复状态机（启动恢复由后续阶段实现）。</p>
 */
@Component
public class IndexRebuildAssembler {

    private static final TypeReference<Map<String, Object>> METADATA_TYPE = new TypeReference<>() {
    };

    private final DocumentRepository documents;
    private final ChunkRepository chunks;
    private final ObjectMapper objectMapper;

    public IndexRebuildAssembler(DocumentRepository documents,
                                 ChunkRepository chunks,
                                 ObjectMapper objectMapper) {
        this.documents = documents;
        this.chunks = chunks;
        this.objectMapper = objectMapper;
    }

    /**
     * 从数据库读取全部 READY 文档与其 Chunk，组装全量重建请求。
     *
     * <p>READY 集合为空时返回 {@code documents: []}，与 Python 契约一致
     * （表示把索引重建为空索引）。</p>
     *
     * @throws IndexRebuildDataException 数据无法无损转换为请求
     */
    public RebuildIndexRequest buildReadyRequest() {
        List<DocumentRecord> readyDocuments = documents.findByStatus(DocumentStatus.READY);
        if (readyDocuments.isEmpty()) {
            return new RebuildIndexRequest(List.of());
        }
        List<String> documentIds = new ArrayList<>(readyDocuments.size());
        for (DocumentRecord document : readyDocuments) {
            documentIds.add(document.id());
        }
        List<ChunkRecord> chunkRecords = chunks.findByDocumentIds(documentIds);
        return assemble(readyDocuments, chunkRecords);
    }

    /**
     * 纯组装逻辑（不访问数据库），便于单独测试。
     *
     * @param readyDocuments 期望为 READY 状态的文档列表（方法内会再次校验状态）
     * @param chunkRecords   这些文档的全部 Chunk（允许包含顺序混乱，内部按 chunk_index 排序）
     * @throws IndexRebuildDataException 状态不符、数据缺失或字段非法
     */
    public RebuildIndexRequest assemble(List<DocumentRecord> readyDocuments, List<ChunkRecord> chunkRecords) {
        if (readyDocuments == null) {
            throw new IndexRebuildDataException("文档列表不能为 null");
        }
        if (chunkRecords == null) {
            throw new IndexRebuildDataException("Chunk 列表不能为 null");
        }

        Map<String, DocumentRecord> readyById = new LinkedHashMap<>();
        for (DocumentRecord document : readyDocuments) {
            if (document == null || document.id() == null || document.id().isBlank()) {
                throw new IndexRebuildDataException("文档记录缺少 id，无法组装重建请求");
            }
            if (!DocumentStatus.READY.equals(document.status())) {
                throw new IndexRebuildDataException(
                        "文档 " + document.id() + " 的状态为 " + document.status() + "，不属于可重建集合");
            }
            if (readyById.put(document.id(), document) != null) {
                throw new IndexRebuildDataException("文档列表中重复出现文档 " + document.id());
            }
        }

        Map<String, List<ChunkRecord>> chunksByDocument = new HashMap<>();
        Set<String> seenChunkIds = new HashSet<>();
        for (ChunkRecord chunk : chunkRecords) {
            if (chunk == null || chunk.id() == null || chunk.id().isBlank()) {
                throw new IndexRebuildDataException("Chunk 记录缺少 id，无法组装重建请求");
            }
            if (!seenChunkIds.add(chunk.id())) {
                throw new IndexRebuildDataException("重建请求中 chunk_id 重复: " + chunk.id());
            }
            String documentId = chunk.documentId();
            if (documentId == null || !readyById.containsKey(documentId)) {
                throw new IndexRebuildDataException(
                        "Chunk " + chunk.id() + " 属于非 READY 文档 " + documentId + "，不应进入重建请求");
            }
            if (!chunk.id().startsWith(documentId + ":")) {
                throw new IndexRebuildDataException(
                        "Chunk " + chunk.id() + " 的 id 与文档 " + documentId + " 前缀不一致");
            }
            chunksByDocument.computeIfAbsent(documentId, key -> new ArrayList<>()).add(chunk);
        }

        List<DocumentRecord> orderedDocuments = new ArrayList<>(readyById.values());
        orderedDocuments.sort(Comparator
                .comparing((DocumentRecord document) -> document.createdAt() == null ? "" : document.createdAt())
                .thenComparing(document -> document.id()));

        List<RebuildDocument> rebuildDocuments = new ArrayList<>(orderedDocuments.size());
        for (DocumentRecord document : orderedDocuments) {
            List<ChunkRecord> documentChunks =
                    chunksByDocument.getOrDefault(document.id(), List.of());
            List<RebuildChunk> rebuildChunks = new ArrayList<>(documentChunks.size());
            List<ChunkRecord> sortedChunks = new ArrayList<>(documentChunks);
            sortedChunks.sort(Comparator.comparingInt(ChunkRecord::chunkIndex));
            for (ChunkRecord chunk : sortedChunks) {
                rebuildChunks.add(toRebuildChunk(chunk));
            }
            rebuildDocuments.add(new RebuildDocument(document.id(), rebuildChunks));
        }
        return new RebuildIndexRequest(rebuildDocuments);
    }

    private RebuildChunk toRebuildChunk(ChunkRecord chunk) {
        if (chunk.content() == null) {
            throw new IndexRebuildDataException("Chunk " + chunk.id() + " 的文本内容为空");
        }
        return new RebuildChunk(
                chunk.id(),
                chunk.chunkIndex(),
                chunk.content(),
                chunk.sourceFile(),
                chunk.sourceType(),
                chunk.pageNumber(),
                chunk.startOffset(),
                chunk.endOffset(),
                parseMetadata(chunk.metadata(), chunk.id()),
                encodeEmbedding(chunk.embedding(), chunk.id()));
    }

    /**
     * 把 SQLite 中的 embedding BLOB（512 维 float32 小端，2048 字节）转为标准 Base64。
     *
     * <p>只做格式转换：先校验长度与有限性（复用 {@link EmbeddingCodec#decode}），
     * 再对原始字节做 Base64 编码，字节内容一个比特都不改。</p>
     */
    private String encodeEmbedding(byte[] embedding, String chunkId) {
        if (embedding == null) {
            throw new IndexRebuildDataException("Chunk " + chunkId + " 的 embedding 为 null");
        }
        if (embedding.length != EmbeddingCodec.BYTE_LENGTH) {
            throw new IndexRebuildDataException(
                    "Chunk " + chunkId + " 的 embedding 长度必须为 " + EmbeddingCodec.BYTE_LENGTH
                            + " 字节，实际为 " + embedding.length + " 字节");
        }
        try {
            EmbeddingCodec.decode(embedding);
        } catch (IllegalArgumentException e) {
            throw new IndexRebuildDataException(
                    "Chunk " + chunkId + " 的 embedding 数值非法: " + e.getMessage(), e);
        }
        return Base64.getEncoder().encodeToString(embedding);
    }

    private Map<String, Object> parseMetadata(String metadataJson, String chunkId) {
        if (metadataJson == null || metadataJson.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(metadataJson, METADATA_TYPE);
            return parsed == null ? Map.of() : parsed;
        } catch (JsonProcessingException e) {
            throw new IndexRebuildDataException(
                    "Chunk " + chunkId + " 的 metadata 不是合法 JSON 对象: " + e.getOriginalMessage(), e);
        }
    }
}
