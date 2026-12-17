package com.localrag.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.localrag.client.DeleteIndexResponse;
import com.localrag.client.InternalAiClient;
import com.localrag.client.ProcessedChunk;
import com.localrag.client.ProcessedDocumentResponse;
import com.localrag.client.exception.InternalAiHttpException;
import com.localrag.client.exception.InternalAiException;
import com.localrag.config.DocumentStorageProperties;
import com.localrag.model.ChunkRecord;
import com.localrag.model.DocumentRecord;
import com.localrag.model.DocumentStatus;
import com.localrag.repository.ChunkRepository;
import com.localrag.repository.DocumentRepository;
import com.localrag.service.exception.DocumentConflictException;
import com.localrag.service.exception.DocumentNotFoundException;
import com.localrag.service.exception.DocumentPayloadTooLargeException;
import com.localrag.service.exception.DocumentProcessingException;
import com.localrag.service.exception.DocumentValidationException;
import com.localrag.service.exception.FileStorageException;
import com.localrag.storage.DocumentStorage;
import com.localrag.util.EmbeddingCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 文档管理业务层：协调文件存储、SQLite 持久化与 Python 内部 AI 服务。
 *
 * <p>一致性原则（见 PHASE 3-C-4-1 修订设计）：
 * SQLite 是唯一业务事实来源；Python 索引是可重建的运行时数据。
 * 上传先提交 SQLite（READY），再同步索引；索引同步失败不回滚已提交数据，
 * 只记录索引同步降级状态（{@link IndexSyncState}）。</p>
 */
@Service
public class DocumentService {

    private static final Logger log = LoggerFactory.getLogger(DocumentService.class);
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("pdf", "docx", "txt");
    private static final int ERROR_MESSAGE_LIMIT = 500;

    private final DocumentRepository documents;
    private final ChunkRepository chunks;
    private final DocumentStorage storage;
    private final InternalAiClient aiClient;
    private final ObjectMapper objectMapper;
    private final DocumentStorageProperties properties;
    private final IndexSyncState indexSyncState;

    public DocumentService(DocumentRepository documents,
                           ChunkRepository chunks,
                           DocumentStorage storage,
                           InternalAiClient aiClient,
                           ObjectMapper objectMapper,
                           DocumentStorageProperties properties,
                           IndexSyncState indexSyncState) {
        this.documents = documents;
        this.chunks = chunks;
        this.storage = storage;
        this.aiClient = aiClient;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.indexSyncState = indexSyncState;
    }

    // ---------- 上传 ----------

    public UploadResult upload(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new DocumentValidationException("上传文件为空");
        }
        String originalName = sanitizeFileName(file.getOriginalFilename());
        String extension = extensionOf(originalName);
        if (!ALLOWED_EXTENSIONS.contains(extension)) {
            throw new DocumentValidationException(
                    "不支持的文档格式: " + extension + "（仅支持 pdf/docx/txt）");
        }
        long size = file.getSize();
        if (size > properties.maxFileSizeBytes()) {
            throw new DocumentPayloadTooLargeException(
                    "文件超过大小限制（最大 " + properties.maxFileSizeBytes() + " 字节）");
        }
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw new FileStorageException("读取上传文件失败", e);
        }

        String documentId = UUID.randomUUID().toString().replace("-", "");
        DocumentStorage.StoredFile stored = storage.save(originalName, content, documentId);
        String now = Instant.now().toString();
        DocumentRecord pending = new DocumentRecord(
                documentId, originalName, extension, size, stored.relativePath(),
                DocumentStatus.PENDING, now, now, null);
        try {
            documents.insert(pending);
        } catch (RuntimeException e) {
            // PENDING 写入失败：清理刚保存的文件，不留下孤儿文件与数据库记录
            storage.delete(stored.relativePath());
            throw e;
        }

        ProcessedDocumentResponse processed;
        try {
            processed = aiClient.processDocument(stored.absolutePath(), documentId);
        } catch (InternalAiException e) {
            markFailed(documentId, "Python 文档处理失败: " + shortMessage(e));
            throw e;
        }

        List<ChunkRecord> chunkRecords = validateAndBuildChunks(documentId, processed, now);
        try {
            documents.saveChunksAndMarkReady(documentId, chunkRecords, Instant.now().toString());
        } catch (RuntimeException e) {
            markFailed(documentId, "写入 Chunk 失败: " + shortMessage(e));
            throw e;
        }

        boolean indexSynced;
        String indexWarning = null;
        try {
            aiClient.indexDocument(documentId, processed.chunks());
            indexSyncState.recordSuccess(documentId);
            indexSynced = true;
        } catch (RuntimeException e) {
            // READY 已提交：不回滚业务数据，不改成 FAILED，只记录索引同步降级
            indexSyncState.recordFailure(documentId, shortMessage(e));
            log.warn("文档 {} 已入库，但索引同步失败: {}", documentId, shortMessage(e));
            indexSynced = false;
            indexWarning = "索引同步失败，文档已入库，可通过索引重建恢复";
        }
        return new UploadResult(documentId, originalName, extension, size,
                DocumentStatus.READY, chunkRecords.size(), indexSynced, indexWarning);
    }

    private List<ChunkRecord> validateAndBuildChunks(String documentId,
                                                     ProcessedDocumentResponse processed,
                                                     String createdAt) {
        if (processed == null || processed.chunks() == null || processed.chunks().isEmpty()) {
            markFailed(documentId, "Python 未解析出任何 Chunk");
            throw new DocumentProcessingException("文档未解析出任何内容，请检查文件");
        }
        if (processed.chunks().size() > properties.maxChunks()) {
            markFailed(documentId, "Chunk 数量超过限制");
            throw new DocumentProcessingException(
                    "Chunk 数量超过限制（最大 " + properties.maxChunks() + "）");
        }
        List<ChunkRecord> records = new ArrayList<>();
        Set<String> chunkIds = new HashSet<>();
        for (int index = 0; index < processed.chunks().size(); index++) {
            ProcessedChunk chunk = processed.chunks().get(index);
            String expectedChunkId = documentId + ":" + String.format("%05d", index);
            if (chunk == null
                    || chunk.chunkId() == null
                    || !expectedChunkId.equals(chunk.chunkId())
                    || chunk.chunkIndex() == null
                    || chunk.chunkIndex() != index
                    || chunk.text() == null
                    || chunk.sourceFile() == null
                    || chunk.sourceType() == null
                    || chunk.pageNumber() == null
                    || chunk.startOffset() == null
                    || chunk.endOffset() == null) {
                markFailed(documentId, "Chunk 数据校验失败");
                throw new DocumentProcessingException("Python 返回的 Chunk 数据校验失败");
            }
            if (!chunkIds.add(chunk.chunkId())) {
                markFailed(documentId, "Chunk 数据重复");
                throw new DocumentProcessingException("Python 返回了重复的 chunk_id");
            }
            byte[] embedding;
            try {
                embedding = Base64.getDecoder().decode(chunk.embeddingBase64());
            } catch (IllegalArgumentException e) {
                markFailed(documentId, "Embedding Base64 非法");
                throw new DocumentProcessingException("Python 返回的 Embedding 不是合法 Base64", e);
            }
            if (embedding.length != EmbeddingCodec.BYTE_LENGTH) {
                markFailed(documentId, "Embedding 长度非法");
                throw new DocumentProcessingException(
                        "Embedding 长度必须为 " + EmbeddingCodec.BYTE_LENGTH + " 字节");
            }
            try {
                EmbeddingCodec.decode(embedding); // 校验 512 维与有限值，不改变数值
            } catch (IllegalArgumentException e) {
                markFailed(documentId, "Embedding 数值非法");
                throw new DocumentProcessingException("Embedding 数值非法: " + e.getMessage(), e);
            }
            records.add(new ChunkRecord(
                    chunk.chunkId(),
                    documentId,
                    index,
                    chunk.text(),
                    chunk.sourceFile(),
                    chunk.sourceType(),
                    chunk.pageNumber(),
                    chunk.startOffset(),
                    chunk.endOffset(),
                    toJson(chunk.metadata()),
                    embedding,
                    createdAt));
        }
        return records;
    }

    // ---------- 查询 ----------

    public List<DocumentSummary> list() {
        List<DocumentSummary> result = new ArrayList<>();
        for (DocumentRecord document : documents.findAll()) {
            result.add(new DocumentSummary(
                    document.id(),
                    document.fileName(),
                    document.fileType(),
                    document.fileSize(),
                    document.status(),
                    chunks.countByDocumentId(document.id()),
                    document.createdAt(),
                    document.updatedAt(),
                    document.errorMessage()));
        }
        return result;
    }

    public DocumentDetail detail(String documentId) {
        DocumentRecord document = documents.findById(documentId)
                .orElseThrow(() -> new DocumentNotFoundException("文档不存在: " + documentId));
        Optional<IndexSyncState.Entry> sync = indexSyncState.find(documentId);
        return new DocumentDetail(
                document.id(),
                document.fileName(),
                document.fileType(),
                document.fileSize(),
                document.status(),
                chunks.countByDocumentId(documentId),
                document.createdAt(),
                document.updatedAt(),
                document.errorMessage(),
                sync.map(IndexSyncState.Entry::synced).orElse(null),
                sync.map(IndexSyncState.Entry::error).orElse(null));
    }

    // ---------- 删除 ----------

    public DeleteResult delete(String documentId) {
        DocumentRecord document = documents.findById(documentId)
                .orElseThrow(() -> new DocumentNotFoundException("文档不存在: " + documentId));
        if (DocumentStatus.PENDING.equals(document.status())) {
            throw new DocumentConflictException("文档正在处理中，请稍后再试");
        }

        documents.markDeleting(documentId, Instant.now().toString());

        try {
            DeleteIndexResponse response = aiClient.deleteIndexDocument(documentId);
            log.debug("索引删除完成: {} (deleted={})", documentId, response.deleted());
        } catch (InternalAiHttpException e) {
            if (e.getStatusCode() != 404) {
                // 索引删除失败：保留 DELETING 状态与 SQLite 记录、文件
                throw e;
            }
        }

        documents.deleteById(documentId); // chunks 级联删除（外键 ON DELETE CASCADE）

        boolean fileDeleted = storage.delete(document.filePath());
        indexSyncState.remove(documentId);
        String message = fileDeleted
                ? "删除成功"
                : "文档记录已删除，但本地文件清理失败，请人工检查";
        if (!fileDeleted) {
            log.warn("文档 {} 记录已删除，但文件清理失败: {}", documentId, document.filePath());
        }
        return new DeleteResult(true, fileDeleted, message);
    }

    // ---------- 内部辅助 ----------

    private void markFailed(String documentId, String reason) {
        try {
            documents.updateStatus(documentId, DocumentStatus.FAILED,
                    truncate(reason), Instant.now().toString());
        } catch (RuntimeException e) {
            log.warn("标记文档 FAILED 失败: {} ({})", documentId, shortMessage(e));
        }
    }

    private String toJson(Map<String, Object> metadata) {
        try {
            return objectMapper.writeValueAsString(metadata == null ? Map.of() : metadata);
        } catch (JsonProcessingException e) {
            throw new DocumentProcessingException("Chunk metadata 序列化失败", e);
        }
    }

    private static String shortMessage(Throwable throwable) {
        String message = throwable.getMessage();
        return truncate(message == null ? throwable.getClass().getSimpleName() : message);
    }

    private static String truncate(String value) {
        if (value == null) {
            return null;
        }
        return value.length() <= ERROR_MESSAGE_LIMIT
                ? value
                : value.substring(0, ERROR_MESSAGE_LIMIT) + "...";
    }

    private static String sanitizeFileName(String originalName) {
        if (originalName == null || originalName.isBlank()) {
            throw new DocumentValidationException("文件名不能为空");
        }
        String fileName;
        try {
            fileName = Path.of(originalName).getFileName().toString();
        } catch (RuntimeException e) {
            throw new DocumentValidationException("文件名不合法");
        }
        if (fileName.isBlank() || ".".equals(fileName) || "..".equals(fileName)) {
            throw new DocumentValidationException("文件名不合法");
        }
        return fileName;
    }

    private static String extensionOf(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase();
    }

    // ---------- 返回结构 ----------

    public record UploadResult(
            String documentId,
            String fileName,
            String fileType,
            long fileSize,
            String status,
            int chunkCount,
            boolean indexSynced,
            String indexWarning
    ) {
    }

    public record DocumentSummary(
            String id,
            String fileName,
            String fileType,
            long fileSize,
            String status,
            int chunkCount,
            String createdAt,
            String updatedAt,
            String errorMessage
    ) {
    }

    public record DocumentDetail(
            String id,
            String fileName,
            String fileType,
            long fileSize,
            String status,
            int chunkCount,
            String createdAt,
            String updatedAt,
            String errorMessage,
            Boolean indexSynced,
            String indexWarning
    ) {
    }

    public record DeleteResult(boolean deleted, boolean fileDeleted, String message) {
    }
}
