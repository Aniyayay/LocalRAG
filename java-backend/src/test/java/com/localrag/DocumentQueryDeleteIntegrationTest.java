package com.localrag;

import com.localrag.model.DocumentRecord;
import com.localrag.model.DocumentStatus;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 文档查询与删除集成测试（真实 SQLite + 临时文件目录 + Mock Python）。
 */
@SpringBootTest
@AutoConfigureMockMvc
class DocumentQueryDeleteIntegrationTest {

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
    private DocumentStorage storage;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void clean() {
        jdbcTemplate.update("DELETE FROM chunks");
        jdbcTemplate.update("DELETE FROM documents");
        PYTHON.reset();
    }

    private String upload(String name, String content, int chunkCount) throws Exception {
        PYTHON.processBodyBuilder = id -> PythonFixtures.documentJson(id, chunkCount);
        MvcResult result = mockMvc.perform(multipart("/api/documents")
                        .file(new MockMultipartFile("file", name, "text/plain",
                                content.getBytes(StandardCharsets.UTF_8))))
                .andExpect(status().isCreated())
                .andReturn();
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        return com.jayway.jsonpath.JsonPath.read(body, "$.documentId");
    }

    @Test
    void listReturnsSummariesWithoutSensitiveData() throws Exception {
        String first = upload("a.txt", "文档A", 2);
        String second = upload("b.txt", "文档B", 1);

        String body = mockMvc.perform(get("/api/documents"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("READY"))
                .andExpect(jsonPath("$[0].fileName").isNotEmpty())
                .andExpect(jsonPath("$[0].chunkCount").isNumber())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertTrue(body.contains(first));
        assertTrue(body.contains(second));
        assertFalse(body.contains("embedding"));
        assertFalse(body.contains(STORAGE_PATH.toString().replace("\\", "\\\\")));
    }

    @Test
    void detailReturnsChunkCountAndNotFound() throws Exception {
        String documentId = upload("a.txt", "文档A", 3);
        mockMvc.perform(get("/api/documents/{id}", documentId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(documentId))
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.chunkCount").value(3))
                .andExpect(jsonPath("$.fileName").value("a.txt"));

        mockMvc.perform(get("/api/documents/{id}", "missing-doc"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void deleteRemovesDocumentFileAndChunksOnlyForTarget() throws Exception {
        String target = upload("a.txt", "文档A", 2);
        String other = upload("b.txt", "文档B", 1);

        DocumentRecord targetRecord = documents.findById(target).orElseThrow();
        mockMvc.perform(delete("/api/documents/{id}", target))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deleted").value(true))
                .andExpect(jsonPath("$.fileDeleted").value(true));

        assertTrue(documents.findById(target).isEmpty());
        assertFalse(storage.existsByRelativePath(targetRecord.filePath()));
        assertTrue(documents.findById(other).isPresent());
        assertTrue(PYTHON.deletedDocumentIds.contains(target));
        assertFalse(PYTHON.deletedDocumentIds.contains(other));

        mockMvc.perform(delete("/api/documents/{id}", "missing-doc"))
                .andExpect(status().isNotFound());
    }

    @Test
    void deletePythonFailureKeepsDeletingStateAndFile() throws Exception {
        String documentId = upload("a.txt", "文档A", 2);
        DocumentRecord record = documents.findById(documentId).orElseThrow();
        PYTHON.deleteStatus = 500;

        mockMvc.perform(delete("/api/documents/{id}", documentId))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("INTERNAL_AI_HTTP_ERROR"));

        DocumentRecord after = documents.findById(documentId).orElseThrow();
        assertEquals(DocumentStatus.DELETING, after.status());
        assertTrue(storage.existsByRelativePath(record.filePath()));
        assertTrue(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM chunks WHERE document_id = ?", Integer.class, documentId) > 0);
    }
}
