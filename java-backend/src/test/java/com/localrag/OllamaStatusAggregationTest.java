package com.localrag;

import com.localrag.service.OllamaConfigStore;
import com.localrag.support.MockPythonServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Ollama 状态聚合测试（PHASE 6-D-2，{@code GET /api/ollama/status}）。
 *
 * <p>逐项验证 Q&amp;A READY 的八个必要条件，并确认"只有 {@code /api/tags} 成功"
 * 不会被误判为 Q&amp;A READY。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
class OllamaStatusAggregationTest {

    private static final MockPythonServer PYTHON;
    private static final Path WORK_DIR;
    private static final Path CONFIG_PATH;

    static {
        try {
            PYTHON = new MockPythonServer();
            WORK_DIR = Files.createDirectories(
                    Path.of(".tmp", "phase-6-d-2", "status", UUID.randomUUID().toString()));
            CONFIG_PATH = WORK_DIR.resolve("config").resolve("localrag.properties");
        } catch (IOException e) {
            throw new IllegalStateException("初始化测试环境失败", e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("localrag.database.path", () -> WORK_DIR.resolve("localrag.db").toString());
        registry.add("localrag.documents.storage-path", () -> WORK_DIR.resolve("uploads").toString());
        registry.add("localrag.internal-ai.base-url", () -> PYTHON.baseUrl());
        registry.add("localrag.config.path", () -> CONFIG_PATH.toString());
    }

    @AfterAll
    static void shutdown() {
        PYTHON.close();
    }

    @Autowired
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() throws IOException {
        PYTHON.reset();
        deleteConfigFile();
    }

    @AfterEach
    void tearDown() throws IOException {
        deleteConfigFile();
    }

    private static void deleteConfigFile() throws IOException {
        if (Files.exists(CONFIG_PATH)) {
            Files.delete(CONFIG_PATH);
        }
    }

    private void writeConfigFile(String content) throws IOException {
        Files.createDirectories(CONFIG_PATH.getParent());
        Files.writeString(CONFIG_PATH, content, StandardCharsets.UTF_8);
    }

    // ---------- 1. Ollama 不可连接 ----------

    @Test
    void unreachableOllamaIsReportedAndQaReadyIsFalse() throws Exception {
        PYTHON.ollamaState = "UNREACHABLE";
        PYTHON.ollamaReachableOverride = false;
        PYTHON.ollamaStatusReason = "无法连接 Ollama（/api/version）：连接被拒绝";
        PYTHON.ollamaStatusErrorKind = "unreachable";

        mockMvc.perform(get("/api/ollama/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.connection.pythonAvailable").value(true))
                .andExpect(jsonPath("$.connection.reachable").value(false))
                .andExpect(jsonPath("$.connection.state").value("UNREACHABLE"))
                .andExpect(jsonPath("$.connection.version").value(nullValue()))
                .andExpect(jsonPath("$.connection.errorKind").value("unreachable"))
                .andExpect(jsonPath("$.models.listAvailable").value(false))
                .andExpect(jsonPath("$.qa.ready").value(false))
                .andExpect(jsonPath("$.qa.reason").value(containsString("无法连接 Ollama")));
    }

    // ---------- 2. tags 读取失败（能连上但列表读不到）----------

    @Test
    void tagsFailureIsDistinctFromEmptyList() throws Exception {
        PYTHON.ollamaTagsFailed = true;
        PYTHON.ollamaStatusReason = "模型列表读取失败：Ollama 返回 HTTP 500（/api/tags）";
        PYTHON.ollamaStatusErrorKind = "http_error";

        mockMvc.perform(get("/api/ollama/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.connection.reachable").value(true))
                .andExpect(jsonPath("$.models.listAvailable").value(false))
                .andExpect(jsonPath("$.models.count").value(nullValue()))
                .andExpect(jsonPath("$.models.installed").value(nullValue()))
                .andExpect(jsonPath("$.models.configuredModelExists").value(nullValue()))
                .andExpect(jsonPath("$.qa.ready").value(false))
                .andExpect(jsonPath("$.qa.reason").value(containsString("模型列表读取失败")));
    }

    // ---------- 3. 模型列表为空 ----------

    @Test
    void emptyModelListIsNotQaReady() throws Exception {
        PYTHON.ollamaInstalledModels = new java.util.concurrent.CopyOnWriteArrayList<>();

        mockMvc.perform(get("/api/ollama/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.models.listAvailable").value(true))
                .andExpect(jsonPath("$.models.count").value(0))
                .andExpect(jsonPath("$.models.installed.length()").value(0))
                .andExpect(jsonPath("$.models.configuredModelExists").value(false))
                .andExpect(jsonPath("$.qa.ready").value(false))
                .andExpect(jsonPath("$.qa.reason").value(containsString("不在已安装列表")));
    }

    // ---------- 4. 配置模型不存在 ----------

    @Test
    void configuredModelMissingIsNotQaReady() throws Exception {
        PYTHON.ollamaInstalledModels = new java.util.concurrent.CopyOnWriteArrayList<>(List.of("other:latest"));
        PYTHON.ollamaCurrentModel = "other:latest";

        mockMvc.perform(get("/api/ollama/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.models.configuredModelExists").value(false))
                .andExpect(jsonPath("$.qa.ready").value(false))
                .andExpect(jsonPath("$.qa.reason").value(containsString("qwen2.5:7b")))
                .andExpect(jsonPath("$.qa.reason").value(containsString("不会自动下载")));
    }

    // ---------- 5. show 预检查失败 ----------

    @Test
    void showFailureIsNotQaReady() throws Exception {
        PYTHON.ollamaShowFailed = true;

        mockMvc.perform(get("/api/ollama/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.models.configuredModelExists").value(true))
                .andExpect(jsonPath("$.qa.showOk").value(false))
                .andExpect(jsonPath("$.qa.ready").value(false))
                .andExpect(jsonPath("$.qa.reason").value(containsString("预检查")));
    }

    // ---------- 6. 运行时模型与配置模型不一致 ----------

    @Test
    void runtimeModelMismatchIsNotQaReady() throws Exception {
        PYTHON.ollamaCurrentModel = "deepseek-r1:7b";

        mockMvc.perform(get("/api/ollama/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.models.configuredModelExists").value(true))
                .andExpect(jsonPath("$.consistency.consistent").value(false))
                .andExpect(jsonPath("$.qa.runtimeMatchesConfig").value(false))
                .andExpect(jsonPath("$.qa.ready").value(false))
                .andExpect(jsonPath("$.qa.reason").value(containsString("不一致")));
    }

    // ---------- 7. 完整预检查通过 ----------

    @Test
    void fullPrecheckPasses() throws Exception {
        mockMvc.perform(get("/api/ollama/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.config.model").value("qwen2.5:7b"))
                .andExpect(jsonPath("$.config.valid").value(true))
                .andExpect(jsonPath("$.connection.pythonAvailable").value(true))
                .andExpect(jsonPath("$.connection.reachable").value(true))
                .andExpect(jsonPath("$.connection.version").value("0.40.21"))
                .andExpect(jsonPath("$.models.listAvailable").value(true))
                .andExpect(jsonPath("$.models.count").value(2))
                .andExpect(jsonPath("$.models.configuredModelExists").value(true))
                .andExpect(jsonPath("$.qa.showOk").value(true))
                .andExpect(jsonPath("$.qa.showSupported").value(true))
                .andExpect(jsonPath("$.qa.checks.length()").value(4))
                .andExpect(jsonPath("$.qa.ready").value(true))
                .andExpect(jsonPath("$.qa.reason").value(nullValue()))
                .andExpect(jsonPath("$.consistency.consistent").value(true))
                .andExpect(jsonPath("$.consistency.consistencyBroken").value(false));
    }

    // ---------- 8. tags 成功但 show 未通过时不得 READY ----------

    @Test
    void tagsSuccessAloneIsNotQaReady() throws Exception {
        PYTHON.ollamaShowUnsupported = true;
        PYTHON.ollamaShowFailed = true;

        mockMvc.perform(get("/api/ollama/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.models.listAvailable").value(true))
                .andExpect(jsonPath("$.models.configuredModelExists").value(true))
                .andExpect(jsonPath("$.qa.showSupported").value(false))
                .andExpect(jsonPath("$.qa.showOk").value(false))
                .andExpect(jsonPath("$.qa.ready").value(false));
    }

    // ---------- 9. 配置非法 ----------

    @Test
    void invalidConfigIsReportedAndBlocksQaReady() throws Exception {
        writeConfigFile("localrag.ollama.proxy-mode=maybe\n");

        mockMvc.perform(get("/api/ollama/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.config.valid").value(false))
                .andExpect(jsonPath("$.config.errors.length()").value(1))
                .andExpect(jsonPath("$.qa.ready").value(false))
                .andExpect(jsonPath("$.qa.reason").value(containsString("配置非法")));
    }

    // ---------- 10. Application READY 与 Q&A READY 解耦 ----------

    @Test
    void applicationStaysReadyWhileQaIsNotReady() throws Exception {
        PYTHON.ollamaState = "UNREACHABLE";
        PYTHON.ollamaReachableOverride = false;
        PYTHON.ollamaStatusReason = "无法连接 Ollama";
        PYTHON.ollamaStatusErrorKind = "unreachable";

        // 应用就绪不受 Ollama 影响
        mockMvc.perform(get("/api/index/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ready").value(true));
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"));
        // 文档管理仍然可用
        mockMvc.perform(get("/api/documents"))
                .andExpect(status().isOk());
        // 但 Q&A 明确不可用
        mockMvc.perform(get("/api/ollama/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.qa.ready").value(false));
    }
}
