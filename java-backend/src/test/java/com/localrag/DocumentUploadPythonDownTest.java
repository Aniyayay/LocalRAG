package com.localrag;

import com.localrag.model.DocumentRecord;
import com.localrag.model.DocumentStatus;
import com.localrag.repository.DocumentRepository;
import com.localrag.storage.DocumentStorage;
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
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Python 内部服务不可达时的上传行为：502、文档 FAILED、文件保留。
 */
@SpringBootTest
@AutoConfigureMockMvc
class DocumentUploadPythonDownTest {

    private static final int CLOSED_PORT = findClosedPort();
    private static final Path STORAGE_PATH;
    private static final Path DB_PATH;

    static {
        try {
            STORAGE_PATH = Files.createDirectories(
                    Path.of(".tmp", "test-docs", UUID.randomUUID().toString()));
            DB_PATH = Files.createDirectories(
                    Path.of(".tmp", "test-db-3c3", UUID.randomUUID().toString())).resolve("localrag.db");
        } catch (IOException e) {
            throw new IllegalStateException("初始化测试环境失败", e);
        }
    }

    private static int findClosedPort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("localrag.database.path", () -> DB_PATH.toString());
        registry.add("localrag.documents.storage-path", () -> STORAGE_PATH.toString());
        registry.add("localrag.internal-ai.base-url", () -> "http://127.0.0.1:" + CLOSED_PORT);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DocumentRepository documents;

    @Autowired
    private DocumentStorage storage;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private com.localrag.service.ReadinessState readiness;

    /**
     * 本用例模拟"启动时 Python 可用、之后不可达"的场景：启动恢复在 Python 不可达时
     * 会把服务保持为未就绪（业务门闸返回 503），因此这里先把就绪状态置为就绪，
     * 以便验证上传链路自身的 502 + FAILED + 保留文件语义。业务门闸本身由
     * {@code BusinessReadinessGateTest} 单独覆盖。
     */
    @BeforeEach
    void clean() {
        jdbcTemplate.update("DELETE FROM chunks");
        jdbcTemplate.update("DELETE FROM documents");
        readiness.markReady();
    }

    @Test
    void unreachablePythonMarksFailedAndKeepsFile() throws Exception {
        mockMvc.perform(multipart("/api/documents")
                        .file(new MockMultipartFile("file", "sample.txt", "text/plain",
                                "内容".getBytes(StandardCharsets.UTF_8))))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("INTERNAL_AI_UNAVAILABLE"));

        DocumentRecord record = documents.findAll().get(0);
        assertEquals(DocumentStatus.FAILED, record.status());
        assertTrue(storage.existsByRelativePath(record.filePath()));
    }
}
