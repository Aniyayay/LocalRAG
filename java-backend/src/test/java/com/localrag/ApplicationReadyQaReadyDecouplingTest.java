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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Application READY 与 Q&amp;A READY 解耦验证（PHASE 6-D-2，对应授权要求 D-2-4）。
 *
 * <p>场景：Python 内部服务健康但 <b>Ollama 不可达</b>（{@code health.status=degraded}）。</p>
 *
 * <p>断言：Java 自身的业务就绪（{@code /api/index/status.ready}）仍为 true、健康检查可用、
 * 文档管理可用；同时 {@code /api/ollama/status.qa.ready} 为 false 并给出原因。
 * 该用例同时证明"Python health.status 没有被当作整个应用的启动判据"。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
class ApplicationReadyQaReadyDecouplingTest {

    /** 结构与真实 Python 健康响应一致，唯一区别是 Ollama 不可达。 */
    private static final String DEGRADED_HEALTH_JSON = """
            {"status":"degraded",
             "service":{"name":"localrag-internal-ai","version":"0.1.0"},
             "embedding":{"model":"bge-small-zh-v1.5","loaded":true,"error":null},
             "index":{"document_count":0,"chunk_count":0,"faiss_ready":true,"bm25_ready":true},
             "ollama":{"reachable":false,"version":null,"error":"无法连接本地 Ollama",
                       "state":"UNREACHABLE","errorKind":"unreachable"}}
            """;

    private static final MockPythonServer PYTHON;
    private static final Path WORK_DIR;

    static {
        try {
            PYTHON = new MockPythonServer();
            WORK_DIR = Files.createDirectories(
                    Path.of(".tmp", "phase-6-d-2", "decoupling", UUID.randomUUID().toString()));
        } catch (IOException e) {
            throw new IllegalStateException("初始化测试环境失败", e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("localrag.database.path", () -> WORK_DIR.resolve("localrag.db").toString());
        registry.add("localrag.documents.storage-path", () -> WORK_DIR.resolve("uploads").toString());
        registry.add("localrag.internal-ai.base-url", () -> PYTHON.baseUrl());
        registry.add("localrag.config.path", () -> WORK_DIR.resolve("config").resolve("localrag.properties").toString());
    }

    @AfterAll
    static void shutdown() {
        PYTHON.close();
    }

    @Autowired
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        PYTHON.reset();
        PYTHON.healthBody = DEGRADED_HEALTH_JSON;
        PYTHON.ollamaState = "UNREACHABLE";
        PYTHON.ollamaReachableOverride = false;
        PYTHON.ollamaStatusReason = "无法连接本地 Ollama（http://127.0.0.1:11434）";
        PYTHON.ollamaStatusErrorKind = "unreachable";
    }

    @Test
    void degradedPythonHealthIsPassedThroughButDoesNotAffectApplicationReadiness() throws Exception {
        // 1) Python 健康如实透传（Java 不篡改、也不用它做就绪判据）
        mockMvc.perform(get("/api/internal/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.health.status").value("degraded"))
                .andExpect(jsonPath("$.health.ollama.reachable").value(false));

        // 2) 应用自身仍然 READY
        mockMvc.perform(get("/api/index/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ready").value(true));
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"));

        // 3) 文档管理可用（未被门闸拦截）
        mockMvc.perform(get("/api/documents"))
                .andExpect(status().isOk());

        // 4) 但 Q&A 明确不可用且给出原因
        mockMvc.perform(get("/api/ollama/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.qa.ready").value(false))
                .andExpect(jsonPath("$.qa.reason").value(containsString("Ollama")));
    }
}