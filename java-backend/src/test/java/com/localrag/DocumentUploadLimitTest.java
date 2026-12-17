package com.localrag;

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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 文件大小限制测试：通过属性把单文件上限调小到 1KB。
 */
@SpringBootTest(properties = {"localrag.documents.max-file-size-bytes=1024"})
@AutoConfigureMockMvc
class DocumentUploadLimitTest {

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
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void clean() {
        jdbcTemplate.update("DELETE FROM chunks");
        jdbcTemplate.update("DELETE FROM documents");
        PYTHON.reset();
    }

    @Test
    void oversizeFileReturns413() throws Exception {
        byte[] big = new byte[2048];
        mockMvc.perform(multipart("/api/documents")
                        .file(new MockMultipartFile("file", "big.txt", "text/plain", big)))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.error").value("PAYLOAD_TOO_LARGE"));
    }

    @Test
    void smallFileAccepted() throws Exception {
        PYTHON.processBodyBuilder = id -> PythonFixtures.documentJson(id, 1);
        mockMvc.perform(multipart("/api/documents")
                        .file(new MockMultipartFile("file", "small.txt", "text/plain",
                                "小文件".getBytes(StandardCharsets.UTF_8))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("READY"));
    }
}
