package com.localrag;

import com.localrag.model.ChatMessageRecord;
import com.localrag.model.ChunkRecord;
import com.localrag.model.DocumentRecord;
import com.localrag.model.DocumentStatus;
import com.localrag.repository.ChatMessageRepository;
import com.localrag.repository.ChunkRepository;
import com.localrag.repository.DocumentRepository;
import com.localrag.util.EmbeddingCodec;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SQLite 持久化集成测试：建表、CRUD、约束、外键、级联删除、BLOB 与事务。
 *
 * <p>使用独立的临时数据库文件（.tmp/test-db-3c2/&lt;uuid&gt;/localrag.db），
 * 不触碰正式运行数据库。</p>
 */
@SpringBootTest
class DatabasePersistenceTest {

    private static final Path TEMP_DB = createTempDatabasePath();

    private static Path createTempDatabasePath() {
        Path path = Path.of(".tmp", "test-db-3c2", UUID.randomUUID().toString(), "localrag.db");
        try {
            Files.createDirectories(path.getParent());
        } catch (IOException e) {
            throw new IllegalStateException("无法创建测试数据库目录", e);
        }
        return path;
    }

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("localrag.database.path", () -> TEMP_DB.toString());
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private ChunkRepository chunkRepository;

    @Autowired
    private ChatMessageRepository chatMessageRepository;

    @BeforeEach
    void cleanTables() {
        jdbcTemplate.update("DELETE FROM chunks");
        jdbcTemplate.update("DELETE FROM documents");
        jdbcTemplate.update("DELETE FROM chat_messages");
    }

    // ---------- 辅助数据 ----------

    private static byte[] sampleEmbeddingBytes() {
        float[] vector = new float[EmbeddingCodec.DIMENSION];
        float value = (float) (1.0 / Math.sqrt(EmbeddingCodec.DIMENSION));
        for (int i = 0; i < vector.length; i++) {
            vector[i] = value;
        }
        return EmbeddingCodec.encode(vector);
    }

    private static DocumentRecord document(String id) {
        return new DocumentRecord(
                id, "sample.txt", "txt", 12L, "data/uploads/sample.txt",
                DocumentStatus.ACTIVE, "2026-12-07T00:00:00Z", "2026-12-07T00:00:00Z", null);
    }

    private static ChunkRecord chunk(String documentId, int index, String content) {
        return new ChunkRecord(
                documentId + ":" + String.format("%05d", index), documentId, index, content,
                "sample.txt", "txt", 1, 0, content.length(),
                "{}", sampleEmbeddingBytes(), "2026-12-07T00:00:00Z");
    }

    // ---------- 初始化 ----------

    @Test
    void schemaCreatesTablesWithConstraintsAndPragmas() {
        List<String> tables = jdbcTemplate.queryForList(
                "SELECT name FROM sqlite_master WHERE type = 'table'", String.class);
        assertTrue(tables.containsAll(List.of("documents", "chunks", "chat_messages")), tables.toString());

        assertEquals(1, jdbcTemplate.queryForObject("PRAGMA foreign_keys", Integer.class));
        assertEquals(5000, jdbcTemplate.queryForObject("PRAGMA busy_timeout", Integer.class));
    }

    @Test
    void reinitializationPreservesExistingData() {
        documentRepository.insert(document("doc-keep"));

        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(dataSource);

        assertTrue(documentRepository.findById("doc-keep").isPresent());
    }

    // ---------- documents ----------

    @Test
    void documentCrudWorks() {
        documentRepository.insert(document("doc-1"));
        assertEquals(document("doc-1"), documentRepository.findById("doc-1").orElseThrow());
        assertTrue(documentRepository.findAll().contains(document("doc-1")));

        assertEquals(1, documentRepository.updateStatus(
                "doc-1", DocumentStatus.FAILED, "解析失败", "2026-12-07T01:00:00Z"));
        DocumentRecord updated = documentRepository.findById("doc-1").orElseThrow();
        assertEquals(DocumentStatus.FAILED, updated.status());
        assertEquals("解析失败", updated.errorMessage());
        assertEquals("2026-12-07T01:00:00Z", updated.updatedAt());

        assertEquals(1, documentRepository.deleteById("doc-1"));
        assertTrue(documentRepository.findById("doc-1").isEmpty());
    }

    @Test
    void documentNotNullConstraintRejectsNullFileName() {
        DocumentRecord invalid = new DocumentRecord(
                "doc-null", null, "txt", 1L, "p", DocumentStatus.ACTIVE,
                "2026-12-07T00:00:00Z", "2026-12-07T00:00:00Z", null);
        assertThrows(DataAccessException.class, () -> documentRepository.insert(invalid));
    }

    // ---------- chunks ----------

    @Test
    void chunksStoreAndQueryOrderedByIndex() {
        documentRepository.insert(document("doc-chunks"));
        List<ChunkRecord> chunks = List.of(
                chunk("doc-chunks", 2, "第三个块"),
                chunk("doc-chunks", 0, "第一个块"),
                chunk("doc-chunks", 1, "第二个块")
        );
        chunkRepository.insertAll(chunks);

        List<ChunkRecord> found = chunkRepository.findByDocumentId("doc-chunks");
        assertEquals(3, found.size());
        assertEquals(List.of(0, 1, 2), found.stream().map(ChunkRecord::chunkIndex).toList());
        assertEquals("第一个块", found.get(0).content());
        assertEquals(EmbeddingCodec.BYTE_LENGTH, found.get(0).embedding().length);
        assertEquals(2048, found.get(0).embedding().length);
    }

    @Test
    void chunkIndexMustBeUniqueWithinDocument() {
        documentRepository.insert(document("doc-unique"));
        chunkRepository.insert(chunk("doc-unique", 0, "A"));
        ChunkRecord duplicateIndex = new ChunkRecord(
                "another-id", "doc-unique", 0, "B", "sample.txt", "txt", 1, 0, 1,
                "{}", sampleEmbeddingBytes(), "2026-12-07T00:00:00Z");
        assertThrows(DataAccessException.class, () -> chunkRepository.insert(duplicateIndex));
    }

    @Test
    void chunkForeignKeyRejectsUnknownDocument() {
        ChunkRecord orphan = new ChunkRecord(
                "orphan:00000", "missing-doc", 0, "x", "sample.txt", "txt", 1, 0, 1,
                "{}", sampleEmbeddingBytes(), "2026-12-07T00:00:00Z");
        assertThrows(DataAccessException.class, () -> chunkRepository.insert(orphan));
    }

    @Test
    void deletingDocumentCascadesToChunks() {
        documentRepository.insert(document("doc-cascade"));
        chunkRepository.insertAll(List.of(
                chunk("doc-cascade", 0, "A"),
                chunk("doc-cascade", 1, "B")
        ));

        documentRepository.deleteById("doc-cascade");

        assertEquals(0, chunkRepository.countByDocumentId("doc-cascade"));
        assertFalse(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM chunks WHERE document_id = 'doc-cascade'", Integer.class) > 0);
    }

    // ---------- chat_messages ----------

    @Test
    void chatMessagesInsertAndQueryByConversationOrdered() {
        long first = chatMessageRepository.insert(new ChatMessageRecord(
                null, "conv-1", "user", "问题一", null, "2026-12-07T00:00:00Z"));
        long second = chatMessageRepository.insert(new ChatMessageRecord(
                null, "conv-1", "assistant", "回答一", "[{\"chunk_id\":\"c1\"}]",
                "2026-12-07T00:00:01Z"));
        long third = chatMessageRepository.insert(new ChatMessageRecord(
                null, "conv-2", "user", "问题二", null, "2026-12-07T00:00:02Z"));

        List<ChatMessageRecord> conv1 = chatMessageRepository.findByConversationId("conv-1");
        assertEquals(2, conv1.size());
        assertEquals("user", conv1.get(0).role());
        assertNull(conv1.get(0).sources());
        assertEquals("assistant", conv1.get(1).role());
        assertEquals("[{\"chunk_id\":\"c1\"}]", conv1.get(1).sources());
        assertTrue(first < second);
        assertTrue(second < third);
    }

    // ---------- 事务 ----------

    @Test
    void transactionCommitsDocumentAndChunksTogether() {
        documentRepository.saveDocumentWithChunks(
                document("doc-tx-ok"),
                List.of(chunk("doc-tx-ok", 0, "A"), chunk("doc-tx-ok", 1, "B")));

        assertTrue(documentRepository.findById("doc-tx-ok").isPresent());
        assertEquals(2, chunkRepository.countByDocumentId("doc-tx-ok"));
    }

    @Test
    void transactionRollsBackWhenChunkInsertFailsMidway() {
        List<ChunkRecord> badChunks = List.of(
                chunk("doc-tx-bad", 0, "A"),
                chunk("doc-tx-bad", 1, "B"),
                chunk("doc-tx-bad", 1, "C")   // 同文档内 chunk_index 重复，事务中途失败
        );

        assertThrows(DataAccessException.class,
                () -> documentRepository.saveDocumentWithChunks(document("doc-tx-bad"), badChunks));

        assertTrue(documentRepository.findById("doc-tx-bad").isEmpty());
        assertEquals(0, chunkRepository.countByDocumentId("doc-tx-bad"));
    }
}
