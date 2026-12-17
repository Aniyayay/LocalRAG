package com.localrag;

import com.localrag.service.OllamaConfigStore;
import com.localrag.service.OllamaModelSwitchService;
import com.localrag.support.MockPythonServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 模型切换一致性测试（PHASE 6-D-2，真实 Spring 上下文 + Mock Python 服务）。
 *
 * <p>覆盖授权要求的一致性组合：Python 成功 + 持久化成功、Python 失败、
 * 持久化失败后回滚、回滚失败后报告不一致、并发修改、以及"不得误报成功"。</p>
 *
 * <p>不连接真实 Ollama，也不启停任何服务。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
class OllamaModelSwitchConsistencyTest {

    private static final MockPythonServer PYTHON;
    private static final Path WORK_DIR;
    private static final Path CONFIG_DIR;
    private static final Path CONFIG_PATH;
    private static final Path BLOCKER;

    static {
        try {
            PYTHON = new MockPythonServer();
            WORK_DIR = Files.createDirectories(
                    Path.of(".tmp", "phase-6-d-2", "switch", UUID.randomUUID().toString()));
            CONFIG_DIR = WORK_DIR.resolve("config");
            CONFIG_PATH = CONFIG_DIR.resolve("localrag.properties");
            BLOCKER = WORK_DIR.resolve("config-as-file");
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

    @Autowired
    private OllamaModelSwitchService switchService;

    @Autowired
    private OllamaConfigStore configStore;

    @BeforeEach
    void setUp() throws IOException {
        PYTHON.reset();
        restoreConfigDir();
    }

    @AfterEach
    void tearDown() throws IOException {
        restoreConfigDir();
        // 清理一致性异常标记：做一次成功的切换即可清除
        if (switchService.consistencyBroken()) {
            PYTHON.reset();
            try {
                switchService.switchTo(OllamaConfigStore.DEFAULT_MODEL);
            } catch (RuntimeException ignored) {
                // 清理失败不影响后续用例的独立断言（每个用例都会重新 reset mock）
            }
        }
    }

    private static void restoreConfigDir() throws IOException {
        if (Files.isRegularFile(CONFIG_DIR)) {
            Files.delete(CONFIG_DIR);
        }
        if (Files.isRegularFile(BLOCKER)) {
            Files.delete(BLOCKER);
        }
        Files.createDirectories(CONFIG_DIR);
        if (Files.exists(CONFIG_PATH)) {
            Files.delete(CONFIG_PATH);
        }
    }

    private void blockConfigDirectory() throws IOException {
        if (Files.exists(CONFIG_PATH)) {
            Files.delete(CONFIG_PATH);
        }
        Files.delete(CONFIG_DIR);
        Files.writeString(BLOCKER, "not a directory", StandardCharsets.UTF_8);
        // 把 config 目录换成同名普通文件：写入时 createDirectories 会失败
        Files.copy(BLOCKER, CONFIG_DIR);
    }

    private MvcResult putModel(String model) throws Exception {
        String body = "{\"model\":\"" + model + "\"}";
        return mockMvc.perform(put("/api/ollama/model")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn();
    }

    // ---------- 1. Python 成功 + 持久化成功 ----------

    @Test
    void pythonSuccessAndPersistSuccess() throws Exception {
        mockMvc.perform(put("/api/ollama/model")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"model\":\"deepseek-r1:7b\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.model").value("deepseek-r1:7b"))
                .andExpect(jsonPath("$.previousModel").value(OllamaConfigStore.DEFAULT_MODEL))
                .andExpect(jsonPath("$.runtimeModel").value("deepseek-r1:7b"))
                .andExpect(jsonPath("$.runtimeObservedBy").value("status"))
                .andExpect(jsonPath("$.persistedModel").value("deepseek-r1:7b"))
                .andExpect(jsonPath("$.persisted").value(true))
                .andExpect(jsonPath("$.verified").value(true));

        assertEquals(List.of("deepseek-r1:7b"), PYTHON.ollamaModelRequests);
        assertEquals("deepseek-r1:7b", configStore.readPersistedModel());
        assertFalse(switchService.consistencyBroken());
    }

    // ---------- 2. Python 失败：不得留下新配置 ----------

    @Test
    void pythonFailureLeavesConfigUntouched() throws Exception {
        PYTHON.ollamaModelPolicy = model -> new MockPythonServer.ModelSwitchReply(
                422, "{\"detail\":\"模型 " + model + " 未安装，本应用不会自动下载模型\",\"error\":\"HTTP_ERROR\"}");

        mockMvc.perform(put("/api/ollama/model")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"model\":\"nope:latest\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error").value("MODEL_NOT_INSTALLED"))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("未安装")));

        assertEquals("qwen2.5:7b", PYTHON.ollamaCurrentModel, "运行时模型必须保持原值");
        assertFalse(Files.exists(CONFIG_PATH), "Python 失败时不得写配置文件");
    }

    @Test
    void pythonUnavailableMapsTo503() throws Exception {
        PYTHON.ollamaModelPolicy = model -> new MockPythonServer.ModelSwitchReply(
                503, "{\"detail\":\"无法连接 Ollama，模型未切换\",\"error\":\"HTTP_ERROR\"}");

        mockMvc.perform(put("/api/ollama/model")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"model\":\"deepseek-r1:7b\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("OLLAMA_UNAVAILABLE"));

        assertFalse(Files.exists(CONFIG_PATH));
    }

    @Test
    void pythonBusyMapsTo409() throws Exception {
        PYTHON.ollamaModelPolicy = model -> new MockPythonServer.ModelSwitchReply(
                409, "{\"detail\":\"当前实例不支持运行时模型切换\",\"error\":\"HTTP_ERROR\"}");

        mockMvc.perform(put("/api/ollama/model")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"model\":\"deepseek-r1:7b\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("SWITCH_BUSY"));
    }

    @Test
    void invalidModelNameIsRejectedBeforeAnyUpstreamCall() throws Exception {
        mockMvc.perform(put("/api/ollama/model")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"model\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));

        assertTrue(PYTHON.ollamaModelRequests.isEmpty(), "名称非法时不应调用 Python");
    }

    @Test
    void emptyBodyIsRejected() throws Exception {
        mockMvc.perform(put("/api/ollama/model").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
    }

    // ---------- 3. 持久化失败 → 回滚 ----------

    @Test
    void persistFailureRollsBackRuntime() throws Exception {
        blockConfigDirectory();

        mockMvc.perform(put("/api/ollama/model")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"model\":\"deepseek-r1:7b\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("CONFIG_PERSIST_FAILED"))
                .andExpect(jsonPath("$.rolledBack").value(true));

        assertEquals(List.of("deepseek-r1:7b", "qwen2.5:7b"), PYTHON.ollamaModelRequests,
                "应当先切换到新模型，然后在持久化失败后回滚旧模型");
        assertEquals("qwen2.5:7b", PYTHON.ollamaCurrentModel, "回滚后运行时模型必须是旧模型");
        assertFalse(switchService.consistencyBroken(), "回滚成功后不应标记为不一致");
    }

    // ---------- 4. 回滚失败 → 明确报告不一致 ----------

    @Test
    void rollbackFailureReportsConsistencyBrokenAndBlocksQaReady() throws Exception {
        blockConfigDirectory();
        PYTHON.ollamaModelPolicy = model -> "qwen2.5:7b".equals(model)
                ? new MockPythonServer.ModelSwitchReply(422, "{\"detail\":\"回滚也被拒绝\"}")
                : new MockPythonServer.ModelSwitchReply(200,
                        "{\"model\":\"" + model + "\",\"previousModel\":\"qwen2.5:7b\",\"persisted\":false}");

        mockMvc.perform(put("/api/ollama/model")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"model\":\"deepseek-r1:7b\"}"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error").value("CONSISTENCY_BROKEN"))
                .andExpect(jsonPath("$.rolledBack").value(false))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("无法恢复一致")));

        assertTrue(switchService.consistencyBroken(), "回滚失败必须置位一致性异常标记");

        // Q&A READY 必须被阻止，且给出原因
        mockMvc.perform(get("/api/ollama/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.qa.ready").value(false))
                .andExpect(jsonPath("$.qa.reason").value(org.hamcrest.Matchers.containsString("无法恢复一致")))
                .andExpect(jsonPath("$.consistency.consistencyBroken").value(true));
    }

    // ---------- 5. 并发修改 ----------

    @Test
    void concurrentSwitchesKeepRuntimeAndPersistedInSync() throws Exception {
        int threads = 2;
        CountDownLatch start = new CountDownLatch(1);
        List<Throwable> errors = new ArrayList<>();
        List<String> results = new ArrayList<>();

        List<Thread> workers = new ArrayList<>();
        for (String model : List.of("deepseek-r1:7b", "qwen2.5:7b")) {
            Thread worker = new Thread(() -> {
                try {
                    start.await(10, TimeUnit.SECONDS);
                    synchronized (results) {
                        results.add(switchService.switchTo(model).model());
                    }
                } catch (Throwable ex) {
                    synchronized (errors) {
                        errors.add(ex);
                    }
                }
            });
            workers.add(worker);
            worker.start();
        }
        start.countDown();
        for (Thread worker : workers) {
            worker.join(60_000);
        }

        assertTrue(errors.isEmpty(), "并发切换不应抛异常：" + errors);
        assertEquals(threads, results.size());

        String persisted = configStore.readPersistedModel();
        assertNotNull(persisted, "并发切换后配置文件必须存在");
        assertEquals(persisted, PYTHON.ollamaCurrentModel, "运行时模型与持久化模型必须一致");
        assertFalse(switchService.consistencyBroken());
        // 两次切换都被串行执行（互不覆盖成一个中间态）
        assertEquals(2, PYTHON.ollamaModelRequests.size());
    }

    // ---------- 6. 状态接口在切换后反映新模型 ----------

    @Test
    void statusReflectsPersistedModelAfterSwitch() throws Exception {
        switchService.switchTo("deepseek-r1:7b");

        mockMvc.perform(get("/api/ollama/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.config.model").value("deepseek-r1:7b"))
                .andExpect(jsonPath("$.config.modelSource").value("file"))
                .andExpect(jsonPath("$.consistency.consistent").value(true))
                .andExpect(jsonPath("$.qa.runtimeMatchesConfig").value(true));
    }
}
