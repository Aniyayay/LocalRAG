package com.localrag;

import com.localrag.support.MockPythonServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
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

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Python 内部服务完全不可用时的状态接口行为（PHASE 6-D-2）。
 *
 * <p>断言两点：</p>
 * <ul>
 *   <li>{@code GET /api/ollama/status} 仍然返回 200，并在 {@code connection} 区块说明
 *       "内部 AI 服务不可用"，而不是把整个状态接口打成 5xx；</li>
 *   <li>{@code /api/ollama/**} 不受业务就绪门闸拦截：即使启动恢复因 Python 不可用而失败
 *       （应用 NOT_READY、{@code /api/documents} 返回 503），状态查询依旧可读。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
class OllamaStatusPythonDownTest {

    private static final Path WORK_DIR;
    private static final int DEAD_PORT;

    static {
        try {
            WORK_DIR = Files.createDirectories(
                    Path.of(".tmp", "phase-6-d-2", "python-down", UUID.randomUUID().toString()));
            DEAD_PORT = freePort();
        } catch (IOException e) {
            throw new IllegalStateException("初始化测试环境失败", e);
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("localrag.database.path", () -> WORK_DIR.resolve("localrag.db").toString());
        registry.add("localrag.documents.storage-path", () -> WORK_DIR.resolve("uploads").toString());
        registry.add("localrag.internal-ai.base-url", () -> "http://127.0.0.1:" + DEAD_PORT);
        registry.add("localrag.internal-ai.connect-timeout", () -> "1s");
        registry.add("localrag.config.path", () -> WORK_DIR.resolve("config").resolve("localrag.properties").toString());
    }

    @Autowired
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        // 无额外准备：Python 端口本来就没有服务
    }

    @Test
    void ollamaStatusStillAnswersWhenPythonIsDown() throws Exception {
        mockMvc.perform(get("/api/ollama/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.connection.pythonAvailable").value(false))
                .andExpect(jsonPath("$.connection.reachable").value(false))
                .andExpect(jsonPath("$.connection.state").value("UNKNOWN"))
                .andExpect(jsonPath("$.models.listAvailable").value(false))
                .andExpect(jsonPath("$.qa.ready").value(false))
                .andExpect(jsonPath("$.qa.reason").value(containsString("内部 AI 服务不可用")));
    }

    @Test
    void ollamaEndpointsBypassBusinessReadinessGate() throws Exception {
        // 启动恢复必然失败（Python 不可用）→ 应用 NOT_READY → 业务接口被门闸拦截
        mockMvc.perform(get("/api/documents"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("SERVICE_NOT_READY"));
        // 但 Ollama 状态查询仍然可读（门闸放行 /api/ollama/**）
        mockMvc.perform(get("/api/ollama/status"))
                .andExpect(status().isOk());
    }

    @Test
    void javaHealthStaysOkEvenWhenPythonIsDown() throws Exception {
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.service").value("localrag-backend"))
                .andExpect(jsonPath("$.status").value("ok"));
    }
}