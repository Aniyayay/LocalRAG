package com.localrag;

import com.localrag.service.ReadinessState;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Python 完全不可用时（连接拒绝）的状态接口行为。
 *
 * <p>启动恢复在 Python 不可达时失败 → 业务保持未就绪；状态接口仍必须可访问，
 * 并明确表达"索引不可用"而不是伪造零统计。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
class IndexStatusPythonUnavailableTest {

    private static final int CLOSED_PORT = findClosedPort();
    private static final Path DB_PATH;
    private static final Path STORAGE_PATH;

    static {
        try {
            STORAGE_PATH = Files.createDirectories(
                    Path.of(".tmp", "phase-3-c-4-5-c", "test-docs", UUID.randomUUID().toString()));
            DB_PATH = Files.createDirectories(
                    Path.of(".tmp", "phase-3-c-4-5-c", "test-db-down", UUID.randomUUID().toString()))
                    .resolve("localrag.db");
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
    private ReadinessState readiness;

    @Test
    void pythonDownKeepsBusinessClosedButStatusVisible() throws Exception {
        assertFalse(readiness.isReady(), "Python 不可达时启动恢复必须失败并保持未就绪");

        mockMvc.perform(get("/api/index/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NOT_READY"))
                .andExpect(jsonPath("$.ready").value(false))
                .andExpect(jsonPath("$.index_available").value(false))
                .andExpect(jsonPath("$.index_error").isNotEmpty())
                .andExpect(jsonPath("$.document_count").doesNotExist())
                .andExpect(jsonPath("$.chunk_count").doesNotExist())
                .andExpect(jsonPath("$.recovery_phase").value("FAILED"))
                .andExpect(jsonPath("$.last_recovery_success").value(false))
                .andExpect(jsonPath("$.reason").value(
                        org.hamcrest.Matchers.containsString("索引重建未成功")));

        mockMvc.perform(get("/api/documents"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("SERVICE_NOT_READY"));

        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"));
    }
}
