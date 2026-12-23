package com.localrag.repository;

import com.localrag.model.ChunkRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * chunks 表数据访问。
 */
@Repository
public class ChunkRepository {

    private static final RowMapper<ChunkRecord> ROW_MAPPER = (rs, rowNum) -> new ChunkRecord(
            rs.getString("id"),
            rs.getString("document_id"),
            rs.getInt("chunk_index"),
            rs.getString("content"),
            rs.getString("source_file"),
            rs.getString("source_type"),
            rs.getInt("page_number"),
            rs.getInt("start_offset"),
            rs.getInt("end_offset"),
            rs.getString("metadata"),
            rs.getBytes("embedding"),
            rs.getString("created_at")
    );

    private final JdbcTemplate jdbcTemplate;

    public ChunkRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void insert(ChunkRecord chunk) {
        jdbcTemplate.update(
                "INSERT INTO chunks (id, document_id, chunk_index, content, source_file, source_type, "
                        + "page_number, start_offset, end_offset, metadata, embedding, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                chunk.id(),
                chunk.documentId(),
                chunk.chunkIndex(),
                chunk.content(),
                chunk.sourceFile(),
                chunk.sourceType(),
                chunk.pageNumber(),
                chunk.startOffset(),
                chunk.endOffset(),
                chunk.metadata(),
                chunk.embedding(),
                chunk.createdAt()
        );
    }

    public void insertAll(List<ChunkRecord> chunks) {
        List<Object[]> batch = new ArrayList<>();
        for (ChunkRecord chunk : chunks) {
            batch.add(new Object[]{
                    chunk.id(), chunk.documentId(), chunk.chunkIndex(), chunk.content(),
                    chunk.sourceFile(), chunk.sourceType(), chunk.pageNumber(),
                    chunk.startOffset(), chunk.endOffset(), chunk.metadata(),
                    chunk.embedding(), chunk.createdAt()
            });
        }
        jdbcTemplate.batchUpdate(
                "INSERT INTO chunks (id, document_id, chunk_index, content, source_file, source_type, "
                        + "page_number, start_offset, end_offset, metadata, embedding, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                batch
        );
    }

    public List<ChunkRecord> findByDocumentId(String documentId) {
        return jdbcTemplate.query(
                "SELECT * FROM chunks WHERE document_id = ? ORDER BY chunk_index",
                ROW_MAPPER,
                documentId
        );
    }

    /**
     * 批量查询多个文档的全部 Chunk（避免按文档逐个查询造成的 N+1）。
     *
     * <p>结果按 document_id、chunk_index 升序返回；传入空集合时直接返回空列表，
     * 不生成 "IN ()" 这类非法 SQL。</p>
     */
    public List<ChunkRecord> findByDocumentIds(Collection<String> documentIds) {
        if (documentIds == null || documentIds.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", Collections.nCopies(documentIds.size(), "?"));
        return jdbcTemplate.query(
                "SELECT * FROM chunks WHERE document_id IN (" + placeholders + ") "
                        + "ORDER BY document_id, chunk_index",
                ROW_MAPPER,
                documentIds.toArray()
        );
    }

    public int countByDocumentId(String documentId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM chunks WHERE document_id = ?",
                Integer.class,
                documentId
        );
        return count == null ? 0 : count;
    }
}
