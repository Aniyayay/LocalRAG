package com.localrag;

import com.localrag.model.ChunkRecord;
import com.localrag.model.DocumentRecord;
import com.localrag.model.DocumentStatus;
import com.localrag.repository.ChunkRepository;
import com.localrag.repository.DocumentRepository;
import com.localrag.storage.DocumentStorage;
import com.localrag.support.MockPythonServer;
import com.localrag.support.PythonFixtures;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 文档上传集成测试：真实 SQLite（临时库）+ 临时文件目录 + Mock Python 服务。
 */
@SpringBootTest
@AutoConfigureMockMvc
class DocumentUploadIntegrationTest {

    private static final MockPythonServer PYTHON;
    private static final Path STORAGE_PATH;
    private static final Path DB_PATH;

    static {
        try {
            PYTHON = new MockPythonServer();
            STORAGE_PATH = Files.createDirectories(
                    Path.of(".tmp", "test-docs", UUID.randomUUID().toString()));
            DB_PATH = Files.createDirectories(
                    Path.of(".tmp", "test-db-3c3", UUID.randomUUID().toString())).resolve("localrag.db");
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
    private MockMvc mockMvc;

    @Autowired
    private DocumentRepository documents;

    @Autowired
    private ChunkRepository chunks;

    @Autowired
    private DocumentStorage storage;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    @BeforeEach
    void resetState() {
        jdbcTemplate.update("DELETE FROM chunks");
        jdbcTemplate.update("DELETE FROM documents");
        PYTHON.reset();
    }

    private static MockMultipartFile file(String name, String content) {
        return new MockMultipartFile("file", name, "text/plain",
                content.getBytes(StandardCharsets.UTF_8));
    }

    private String uploadAndGetId(String name, String content, int chunkCount) throws Exception {
        PYTHON.processBodyBuilder = id -> PythonFixtures.documentJson(id, chunkCount);
        MvcResult result = mockMvc.perform(multipart("/api/documents").file(file(name, content)))
                .andExpect(status().isCreated())
                .andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        return com.jayway.jsonpath.JsonPath.read(body, "$.documentId");
    }

    @Test
    void uploadTxtSuccess() throws Exception {
        PYTHON.processBodyBuilder = id -> PythonFixtures.documentJson(id, 2);
        byte[] content = "研究所成立于2007年。".getBytes(StandardCharsets.UTF_8);
        MvcResult result = mockMvc.perform(multipart("/api/documents")
                        .file(new MockMultipartFile("file", "sample.txt", "text/plain", content)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.chunkCount").value(2))
                .andExpect(jsonPath("$.indexSynced").value(true))
                .andExpect(jsonPath("$.fileName").value("sample.txt"))
                .andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        String documentId = com.jayway.jsonpath.JsonPath.read(body, "$.documentId");
        assertFalse(documentId.isBlank());

        assertEquals(documentId, PYTHON.lastDocumentId);
        assertEquals("sample.txt", PYTHON.lastFileName);
        assertArrayEquals(content, PYTHON.lastFileBytes);
        assertTrue(PYTHON.lastIndexJson.contains(documentId));

        DocumentRecord stored = documents.findById(documentId).orElseThrow();
        assertEquals(DocumentStatus.READY, stored.status());
        List<ChunkRecord> rows = chunks.findByDocumentId(documentId);
        assertEquals(2, rows.size());
        assertEquals(2048, rows.get(0).embedding().length);
        assertEquals("sample.txt", rows.get(0).sourceFile());
    }

    @Test
    void uploadPdfSuccess() throws Exception {
        PYTHON.processBodyBuilder = id -> PythonFixtures.documentJson(id, 1);
        mockMvc.perform(multipart("/api/documents").file(file("report.pdf", "dummy-pdf-bytes")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("READY"));
    }

    @Test
    void uploadDocxSuccess() throws Exception {
        PYTHON.processBodyBuilder = id -> PythonFixtures.documentJson(id, 1);
        mockMvc.perform(multipart("/api/documents").file(file("report.docx", "dummy-docx-bytes")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("READY"));
    }

    @Test
    void uploadUnsupportedFormatRejected() throws Exception {
        mockMvc.perform(multipart("/api/documents").file(file("note.md", "# x")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
    }

    @Test
    void uploadEmptyFileRejected() throws Exception {
        mockMvc.perform(multipart("/api/documents")
                        .file(new MockMultipartFile("file", "empty.txt", "text/plain", new byte[0])))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
    }

    @Test
    void uploadPythonErrorMarksFailed() throws Exception {
        PYTHON.processStatus = 500;
        mockMvc.perform(multipart("/api/documents").file(file("sample.txt", "内容")))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("INTERNAL_AI_HTTP_ERROR"));

        DocumentRecord failed = findOnlyFailedDocument();
        assertEquals(DocumentStatus.FAILED, failed.status());
        assertTrue(storage.existsByRelativePath(failed.filePath()));
    }

    @Test
    void uploadInvalidEmbeddingRejected() throws Exception {
        PYTHON.processBodyBuilder = PythonFixtures::documentJsonWithBadEmbedding;
        mockMvc.perform(multipart("/api/documents").file(file("sample.txt", "内容")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error").value("PROCESSING_FAILED"));
        assertEquals(DocumentStatus.FAILED, findOnlyFailedDocument().status());
    }

    @Test
    void uploadEmptyChunksRejected() throws Exception {
        PYTHON.processBodyBuilder = id -> PythonFixtures.documentJson(id, 0);
        mockMvc.perform(multipart("/api/documents").file(file("sample.txt", "内容")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error").value("PROCESSING_FAILED"));
        assertEquals(DocumentStatus.FAILED, findOnlyFailedDocument().status());
    }

    @Test
    void uploadBadChunkIdRejected() throws Exception {
        PYTHON.processBodyBuilder = PythonFixtures::documentJsonWithBadChunkId;
        mockMvc.perform(multipart("/api/documents").file(file("sample.txt", "内容")))
                .andExpect(status().isUnprocessableEntity());
        assertEquals(DocumentStatus.FAILED, findOnlyFailedDocument().status());
    }

    @Test
    void indexSyncFailureKeepsDocumentReady() throws Exception {
        PYTHON.indexStatus = 500;
        mockMvc.perform(multipart("/api/documents").file(file("sample.txt", "内容")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.indexSynced").value(false))
                .andExpect(jsonPath("$.indexWarning").isNotEmpty());

        DocumentRecord stored = documents.findAll().get(0);
        assertEquals(DocumentStatus.READY, stored.status());
        assertTrue(chunks.countByDocumentId(stored.id()) > 0);
    }

    private DocumentRecord findOnlyFailedDocument() {
        DocumentRecord latest = documents.findAll().get(0);
        assertEquals(DocumentStatus.FAILED, latest.status(), "最新文档应为 FAILED");
        return latest;
    }
}
