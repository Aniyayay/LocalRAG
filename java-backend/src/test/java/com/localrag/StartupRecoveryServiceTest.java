package com.localrag;

import com.localrag.model.DocumentStatus;
import com.localrag.repository.DocumentRepository;
import com.localrag.service.ReadinessState;
import com.localrag.service.StartupRecoveryService;
import com.localrag.storage.DocumentStorage;
import com.localrag.support.MockPythonServer;
import com.localrag.support.PythonFixtures;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 启动恢复集成测试（真实 SQLite + 临时文档目录 + Mock Python 服务）。
 *
 * <p>覆盖：READY 重建、空集合重建、非 READY 排除、PENDING 收敛、DELETING 续删与失败保留、
 * 重建失败/计数不一致保持未就绪、恢复成功后业务可用、重复触发不重复重建。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
class StartupRecoveryServiceTest {

    private static final MockPythonServer PYTHON;
    private static final Path DB_PATH;
    private static final Path STORAGE_PATH;
    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    static {
        try {
            PYTHON = new MockPythonServer();
            STORAGE_PATH = Files.createDirectories(
                    Path.of(".tmp", "phase-3-c-4-5-b", "test-docs", UUID.randomUUID().toString()));
            DB_PATH = Files.createDirectories(
                    Path.of(".tmp", "phase-3-c-4-5-b", "test-db", UUID.randomUUID().toString()))
                    .resolve("localrag.db");
        } catch (IOException e) {
            throw new IllegalStateException("初始化测试环境失败", e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("localrag.database.path", () -> DB_PATH.toString());
        registry.add("localrag.documents.storage-path", () -> STORAGE_PATH.toString());
        registry.add("localrag.internal-ai.base-url", () -> PYTHON.baseUrl());
    }

    @AfterAll
    static void shutdown() {
        PYTHON.close();
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private DocumentRepository documentRepository;
    @Autowired
    private DocumentStorage documentStorage;
    @Autowired
    private StartupRecoveryService recoveryService;
    @Autowired
    private ReadinessState readiness;
    @Autowired
    private MockMvc mockMvc;

    @BeforeEach
    void reset() {
        PYTHON.reset();
        jdbcTemplate.update("DELETE FROM documents");
        readiness.markNotReady("测试重置：等待恢复执行");
    }

    // ---------- 辅助 ----------

    private String insertDocument(String id, String status) {
        int order = SEQUENCE.incrementAndGet();
        String timestamp = String.format("2026-12-08T00:00:%02dZ", order % 60);
        // 同一测试类共用存储根目录：先清掉上一条测试可能留下的同名文件，避免 CREATE_NEW 冲突。
        documentStorage.delete(id + "/" + id + ".txt");
        String relativePath = documentStorage.save(id + ".txt",
                ("内容-" + id).getBytes(StandardCharsets.UTF_8), id).relativePath();
        jdbcTemplate.update(
                "INSERT INTO documents (id, file_name, file_type, file_size, file_path, status, "
                        + "created_at, updated_at, error_message) VALUES (?, ?, 'txt', 10, ?, ?, ?, ?, NULL)",
                id, id + ".txt", relativePath, status, timestamp, timestamp);
        return id;
    }

    private void insertChunk(String documentId, int chunkIndex, byte[] embedding) {
        jdbcTemplate.update(
                "INSERT INTO chunks (id, document_id, chunk_index, content, source_file, source_type, "
                        + "page_number, start_offset, end_offset, metadata, embedding, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                documentId + ":" + String.format("%05d", chunkIndex),
                documentId, chunkIndex, "第" + chunkIndex + "块", documentId + ".txt", "txt",
                1, chunkIndex * 10, chunkIndex * 10 + 5, "{}",
                embedding, "2026-12-08T00:00:00Z");
    }

    private String statusOf(String documentId) {
        return jdbcTemplate.queryForObject("SELECT status FROM documents WHERE id = ?",
                String.class, documentId);
    }

    private String errorMessageOf(String documentId) {
        return jdbcTemplate.queryForObject("SELECT error_message FROM documents WHERE id = ?",
                String.class, documentId);
    }

    private boolean documentExists(String documentId) {
        return documentRepository.findById(documentId).isPresent();
    }

    private String filePathOf(String documentId) {
        return jdbcTemplate.queryForObject("SELECT file_path FROM documents WHERE id = ?",
                String.class, documentId);
    }

    private void insertReadyDocument(String id, int chunkCount) {
        insertDocument(id, DocumentStatus.READY);
        for (int i = 0; i < chunkCount; i++) {
            insertChunk(id, i, PythonFixtures.embeddingBytes());
        }
    }

    // ---------- A. 基本重建流程 ----------

    @Test
    void readyDocumentsAreRebuiltOnRecovery() {
        insertReadyDocument("ready-1", 2);
        insertReadyDocument("ready-2", 1);
        PYTHON.rebuildBody = PythonFixtures.rebuildResponseJson(2, 3);

        StartupRecoveryService.RecoveryReport report = recoveryService.recover();

        assertEquals(2, report.readyDocuments());
        assertEquals(3, report.chunkCount());
        assertTrue(report.indexOk());
        assertTrue(report.ready());
        assertFalse(report.degraded());
        assertTrue(readiness.isReady());
        assertTrue(PYTHON.lastRebuildJson.contains("ready-1"));
        assertTrue(PYTHON.lastRebuildJson.contains("ready-2"));
    }

    @Test
    void emptyReadySetRebuildsEmptyIndex() {
        PYTHON.rebuildBody = PythonFixtures.rebuildResponseJson(0, 0);

        StartupRecoveryService.RecoveryReport report = recoveryService.recover();

        assertEquals(0, report.readyDocuments());
        assertEquals(0, report.chunkCount());
        assertTrue(report.ready());
        assertTrue(PYTHON.lastRebuildJson.contains("\"documents\":[]"));
    }

    @Test
    void failedDocumentIsExcludedFromRebuild() {
        insertReadyDocument("ready-doc", 1);
        insertDocument("failed-doc", DocumentStatus.FAILED);
        insertChunk("failed-doc", 0, PythonFixtures.embeddingBytes());
        PYTHON.rebuildBody = PythonFixtures.rebuildResponseJson(1, 1);

        StartupRecoveryService.RecoveryReport report = recoveryService.recover();

        assertEquals(1, report.readyDocuments());
        assertTrue(PYTHON.lastRebuildJson.contains("ready-doc"));
        assertFalse(PYTHON.lastRebuildJson.contains("failed-doc"));
        assertEquals(DocumentStatus.FAILED, statusOf("failed-doc"));
        assertTrue(report.ready());
    }

    // ---------- B. PENDING 恢复 ----------

    @Test
    void pendingDocumentIsConvergedToFailedAndExcluded() {
        insertDocument("pending-doc", DocumentStatus.PENDING);
        insertChunk("pending-doc", 0, PythonFixtures.embeddingBytes());
        PYTHON.rebuildBody = PythonFixtures.rebuildResponseJson(0, 0);

        StartupRecoveryService.RecoveryReport report = recoveryService.recover();

        assertEquals(1, report.convergedPendingDocuments());
        assertEquals(DocumentStatus.FAILED, statusOf("pending-doc"));
        assertTrue(errorMessageOf("pending-doc").contains("启动恢复"));
        assertFalse(PYTHON.lastRebuildJson.contains("pending-doc"));
        assertTrue(report.ready());
    }

    @Test
    void convergedFailedDocumentCanBeDeletedThroughExistingApi() throws Exception {
        insertDocument("pending-doc", DocumentStatus.PENDING);
        PYTHON.rebuildBody = PythonFixtures.rebuildResponseJson(0, 0);
        recoveryService.recover();

        mockMvc.perform(delete("/api/documents/{id}", "pending-doc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deleted").value(true));

        assertFalse(documentExists("pending-doc"));
    }

    // ---------- C. DELETING 恢复 ----------

    @Test
    void deletingDocumentIsContinuationDeletedAndExcluded() {
        insertDocument("deleting-doc", DocumentStatus.DELETING);
        insertChunk("deleting-doc", 0, PythonFixtures.embeddingBytes());
        String relativePath = filePathOf("deleting-doc");
        assertTrue(documentStorage.existsByRelativePath(relativePath));
        PYTHON.rebuildBody = PythonFixtures.rebuildResponseJson(0, 0);

        StartupRecoveryService.RecoveryReport report = recoveryService.recover();

        assertEquals(1, report.deletedDocuments());
        assertTrue(report.deletingFailures().isEmpty());
        assertFalse(documentExists("deleting-doc"));
        assertFalse(documentStorage.existsByRelativePath(relativePath));
        assertTrue(PYTHON.deletedDocumentIds.contains("deleting-doc"));
        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM chunks WHERE document_id = ?", Integer.class, "deleting-doc"));
        assertTrue(report.ready());
    }

    @Test
    void deletingWhenIndexAlreadyAbsentIsIdempotent() {
        insertDocument("deleting-doc", DocumentStatus.DELETING);
        String relativePath = filePathOf("deleting-doc");
        PYTHON.deleteBody = "{\"deleted\":false}";
        PYTHON.rebuildBody = PythonFixtures.rebuildResponseJson(0, 0);

        StartupRecoveryService.RecoveryReport report = recoveryService.recover();

        assertEquals(1, report.deletedDocuments());
        assertTrue(report.deletingFailures().isEmpty());
        assertFalse(documentExists("deleting-doc"));
        assertFalse(documentStorage.existsByRelativePath(relativePath));
        assertTrue(report.ready());
    }

    @Test
    void deletingFailureKeepsRowAndFileAndMarksDegraded() {
        insertDocument("deleting-doc", DocumentStatus.DELETING);
        insertChunk("deleting-doc", 0, PythonFixtures.embeddingBytes());
        String relativePath = filePathOf("deleting-doc");
        PYTHON.deleteStatus = 500;
        PYTHON.deleteBody = "{\"detail\":\"内部服务错误\",\"error\":\"RuntimeError\"}";
        PYTHON.rebuildBody = PythonFixtures.rebuildResponseJson(0, 0);

        StartupRecoveryService.RecoveryReport report = recoveryService.recover();

        assertEquals(0, report.deletedDocuments());
        assertEquals(1, report.deletingFailures().size());
        assertTrue(report.deletingFailures().get(0).startsWith("deleting-doc"));
        assertEquals(DocumentStatus.DELETING, statusOf("deleting-doc"));
        assertTrue(documentStorage.existsByRelativePath(relativePath));
        assertTrue(PYTHON.lastRebuildJson.contains("\"documents\":[]"));
        assertTrue(report.ready());
        assertTrue(report.degraded());
        assertTrue(report.reason().contains("DELETING"));
    }

    // ---------- D. 重建失败 ----------

    @Test
    void rebuildFailureKeepsNotReady() {
        insertReadyDocument("ready-doc", 1);
        PYTHON.rebuildStatus = 500;
        PYTHON.rebuildBody = "{\"detail\":\"内部服务错误\",\"error\":\"RuntimeError\"}";

        StartupRecoveryService.RecoveryReport report = recoveryService.recover();

        assertFalse(report.indexOk());
        assertFalse(report.ready());
        assertFalse(readiness.isReady());
        assertTrue(report.reason().contains("索引重建未成功"));
    }

    @Test
    void countMismatchKeepsNotReady() {
        insertReadyDocument("ready-doc", 1);
        PYTHON.rebuildBody = PythonFixtures.rebuildResponseJson(9, 9);

        StartupRecoveryService.RecoveryReport report = recoveryService.recover();

        assertFalse(report.indexOk());
        assertFalse(report.ready());
        assertTrue(report.rebuildError().contains("不一致"));
    }

    @Test
    void invalidEmbeddingKeepsNotReadyWithoutRebuild() {
        insertDocument("bad-doc", DocumentStatus.READY);
        insertChunk("bad-doc", 0, new byte[100]);

        StartupRecoveryService.RecoveryReport report = recoveryService.recover();

        assertFalse(report.indexOk());
        assertFalse(report.ready());
        assertTrue(report.rebuildError().contains("数据组装失败"));
        assertEquals(0, PYTHON.rebuildRequests.get());
    }

    // ---------- E. 幂等 ----------

    @Test
    void repeatedRunDoesNotTriggerSecondRebuild() {
        PYTHON.rebuildBody = PythonFixtures.rebuildResponseJson(0, 0);

        recoveryService.run(null);
        recoveryService.run(null);

        assertEquals(0, PYTHON.rebuildRequests.get(),
                "应用启动时已执行过一次恢复，本次重复触发不应再次重建");
    }

    @Test
    void recoveryStateIsObservableForDiagnostics() {
        PYTHON.rebuildBody = PythonFixtures.rebuildResponseJson(0, 0);

        recoveryService.recover();

        assertTrue(readiness.isReady());
        assertFalse(readiness.isDegraded());
        assertEquals("启动恢复完成", readiness.reason());
        assertTrue(readiness.updatedAt() != null && !readiness.updatedAt().isBlank());
    }

    @Test
    void staticAssetsAndHealthAreNotAffectedByRecovery() throws Exception {
        readiness.markNotReady("启动恢复进行中");

        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"));
    }

    @Test
    void readyDocumentListRemainsAvailableAfterRecovery() throws Exception {
        insertReadyDocument("ready-doc", 1);
        PYTHON.rebuildBody = PythonFixtures.rebuildResponseJson(1, 1);
        recoveryService.recover();

        mockMvc.perform(get("/api/documents"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value("ready-doc"))
                .andExpect(jsonPath("$[0].status").value(DocumentStatus.READY));
    }

    @Test
    void recoveryReportListsDocumentsForDiagnostics() {
        insertReadyDocument("ready-a", 1);
        insertReadyDocument("ready-b", 2);
        PYTHON.rebuildBody = PythonFixtures.rebuildResponseJson(2, 3);

        StartupRecoveryService.RecoveryReport report = recoveryService.recover();

        assertEquals(List.of(), report.deletingFailures());
        assertEquals(List.of(), report.pendingFailures());
        assertEquals(2, report.readyDocuments());
        assertEquals(3, report.chunkCount());
        assertEquals(null, report.rebuildError());
    }
}
