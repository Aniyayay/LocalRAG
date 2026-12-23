package com.localrag.repository;

import com.localrag.model.DocumentRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * documents 表数据访问。
 */
@Repository
public class DocumentRepository {

    private static final RowMapper<DocumentRecord> ROW_MAPPER = (rs, rowNum) -> new DocumentRecord(
            rs.getString("id"),
            rs.getString("file_name"),
            rs.getString("file_type"),
            rs.getLong("file_size"),
            rs.getString("file_path"),
            rs.getString("status"),
            rs.getString("created_at"),
            rs.getString("updated_at"),
            rs.getString("error_message")
    );

    private final JdbcTemplate jdbcTemplate;
    private final ChunkRepository chunkRepository;

    public DocumentRepository(JdbcTemplate jdbcTemplate, ChunkRepository chunkRepository) {
        this.jdbcTemplate = jdbcTemplate;
        this.chunkRepository = chunkRepository;
    }

    public void insert(DocumentRecord document) {
        jdbcTemplate.update(
                "INSERT INTO documents (id, file_name, file_type, file_size, file_path, status, "
                        + "created_at, updated_at, error_message) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                document.id(),
                document.fileName(),
                document.fileType(),
                document.fileSize(),
                document.filePath(),
                document.status(),
                document.createdAt(),
                document.updatedAt(),
                document.errorMessage()
        );
    }

    public Optional<DocumentRecord> findById(String id) {
        List<DocumentRecord> rows = jdbcTemplate.query(
                "SELECT * FROM documents WHERE id = ?",
                ROW_MAPPER,
                id
        );
        return rows.stream().findFirst();
    }

    public List<DocumentRecord> findAll() {
        return jdbcTemplate.query(
                "SELECT * FROM documents ORDER BY created_at DESC, id",
                ROW_MAPPER
        );
    }

    /**
     * 按状态查询文档（用于索引重建等需要按业务状态筛选的场景）。
     *
     * <p>排序固定为 created_at 升序 + id，保证同一状态下的输出顺序稳定，
     * 便于重建请求与测试结果可复现。</p>
     */
    public List<DocumentRecord> findByStatus(String status) {
        return jdbcTemplate.query(
                "SELECT * FROM documents WHERE status = ? ORDER BY created_at, id",
                ROW_MAPPER,
                status
        );
    }

    public int updateStatus(String id, String status, String errorMessage, String updatedAt) {
        return jdbcTemplate.update(
                "UPDATE documents SET status = ?, error_message = ?, updated_at = ? WHERE id = ?",
                status,
                errorMessage,
                updatedAt,
                id
        );
    }

    public int deleteById(String id) {
        return jdbcTemplate.update("DELETE FROM documents WHERE id = ?", id);
    }

    /**
     * 在同一事务中写入文档与其全部 Chunk。
     *
     * <p>任一步失败（例如 chunk_index 冲突）都会回滚整个事务，
     * 不会留下"文档存在但 Chunk 缺失/部分缺失"的中间状态。</p>
     */
    @Transactional
    public void saveDocumentWithChunks(DocumentRecord document, List<com.localrag.model.ChunkRecord> chunks) {
        insert(document);
        chunkRepository.insertAll(chunks);
    }

    /**
     * 在同一事务中写入全部 Chunk 并把文档置为 READY（上传主流程使用）。
     *
     * <p>Chunk 写入与状态更新必须同生共死：任一步失败整体回滚，
     * 文档保持 PENDING（由调用方标记 FAILED），不会出现 READY 但 Chunk 缺失的状态。</p>
     */
    @Transactional
    public void saveChunksAndMarkReady(String documentId, List<com.localrag.model.ChunkRecord> chunks,
                                       String updatedAt) {
        chunkRepository.insertAll(chunks);
        int updated = updateStatus(documentId, com.localrag.model.DocumentStatus.READY, null, updatedAt);
        if (updated != 1) {
            throw new IllegalStateException("更新文档状态失败: " + documentId);
        }
    }

    /**
     * 把文档置为 DELETING（删除流程第一步，单条 UPDATE 即完整）。
     */
    @Transactional
    public void markDeleting(String documentId, String updatedAt) {
        updateStatus(documentId, com.localrag.model.DocumentStatus.DELETING, null, updatedAt);
    }
}
