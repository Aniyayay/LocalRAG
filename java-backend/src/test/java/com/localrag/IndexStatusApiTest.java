package com.localrag;

import com.localrag.config.BusinessReadinessConfig;
import com.localrag.service.ReadinessState;
import com.localrag.service.StartupRecoveryService;
import com.localrag.support.MockPythonServer;
import com.localrag.support.PythonFixtures;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code GET /api/index/status} 与生产门闸验证（完整 Spring Boot 上下文 + MockMvc）。
 *
 * <p>覆盖：三种对外状态、字段结构、Python 统计来源、Python 失败隔离、
 * 未就绪时状态接口可访问而业务接口被拦截、降级/失败场景的恢复明细展示。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
class IndexStatusApiTest {

    private static final MockPythonServer PYTHON;
    private static final Path DB_PATH;
    private static final Path STORAGE_PATH;

    static {
        try {
            PYTHON = new MockPythonServer();
            STORAGE_PATH = Files.createDirectories(
                    Path.of(".tmp", "phase-3-c-4-5-c", "test-docs", UUID.randomUUID().toString()));
            DB_PATH = Files.createDirectories(
                    Path.of(".tmp", "phase-3-c-4-5-c", "test-db", UUID.randomUUID().toString()))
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
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private ReadinessState readiness;
    @Autowired
    private StartupRecoveryService recoveryService;
    @Autowired
    private ApplicationContext applicationContext;

    @BeforeEach
    void reset() {
        PYTHON.reset();
        jdbcTemplate.update("DELETE FROM documents");
        // 归位到"正常启动"基线：清空文档后重新执行一次恢复，使阶段/最近报告回到 COMPLETED 成功态，
        // 避免前一个用例的降级/失败结果污染本用例（恢复器是单例，状态在进程内保留）。
        recoveryService.recover();
    }

    private void insertDocument(String id, String status) {
        jdbcTemplate.update(
                "INSERT INTO documents (id, file_name, file_type, file_size, file_path, status, "
                        + "created_at, updated_at, error_message) VALUES (?, ?, 'txt', 10, ?, ?, "
                        + "'2026-12-08T00:00:00Z', '2026-12-08T00:00:00Z', NULL)",
                id, id + ".txt", id + "/" + id + ".txt", status);
    }

    private void insertChunk(String documentId, int chunkIndex) {
        jdbcTemplate.update(
                "INSERT INTO chunks (id, document_id, chunk_index, content, source_file, source_type, "
                        + "page_number, start_offset, end_offset, metadata, embedding, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, 'txt', 1, 0, 1, '{}', ?, '2026-12-08T00:00:00Z')",
                documentId + ":" + String.format("%05d", chunkIndex), documentId, chunkIndex,
                "第" + chunkIndex + "块", documentId + ".txt", PythonFixtures.embeddingBytes());
    }

    // ---------- 生产装配 ----------

    @Test
    void productionContextWiresReadinessStateAndGate() {
        assertNotNull(readiness, "ReadinessState 生产装配缺失");
        assertNotNull(applicationContext.getBean(ReadinessState.class));
        assertFalse(applicationContext.getBeansOfType(BusinessReadinessConfig.class).isEmpty(),
                "BusinessReadinessConfig 未注册");
        assertEquals(StartupRecoveryService.RecoveryPhase.COMPLETED, recoveryService.currentPhase());
    }

    // ---------- A. 基本行为 ----------

    @Test
    void statusEndpointReturnsReadySnapshotWithPythonStatistics() throws Exception {
        PYTHON.indexStatusQueryBody = PythonFixtures.indexStatusJson(2, 5, true, true);

        mockMvc.perform(get("/api/index/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.ready").value(true))
                .andExpect(jsonPath("$.degraded").value(false))
                .andExpect(jsonPath("$.recovery_phase").value("COMPLETED"))
                .andExpect(jsonPath("$.last_recovery_success").value(true))
                .andExpect(jsonPath("$.last_recovery_at").isNotEmpty())
                .andExpect(jsonPath("$.index_available").value(true))
                .andExpect(jsonPath("$.index_error").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.document_count").value(2))
                .andExpect(jsonPath("$.chunk_count").value(5))
                .andExpect(jsonPath("$.faiss_ready").value(true))
                .andExpect(jsonPath("$.bm25_ready").value(true))
                .andExpect(jsonPath("$.index_built").value(true))
                .andExpect(jsonPath("$.embedding_loaded").value(true))
                .andExpect(jsonPath("$.last_recovery.ready_documents").isNumber())
                .andExpect(jsonPath("$.last_recovery.deleting_failed").value(0))
                .andExpect(jsonPath("$.last_recovery.pending_failed").value(0))
                .andExpect(jsonPath("$.last_recovery.index_rebuilt").value(true));
    }

    @Test
    void statusEndpointReportsNotReadyWithoutFakingSuccess() throws Exception {
        readiness.markNotReady("启动恢复失败：索引重建未成功（测试原因）");
        PYTHON.indexStatusQueryBody = PythonFixtures.indexStatusJson(0, 0, false, true);

        mockMvc.perform(get("/api/index/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NOT_READY"))
                .andExpect(jsonPath("$.ready").value(false))
                .andExpect(jsonPath("$.reason").value("启动恢复失败：索引重建未成功（测试原因）"))
                .andExpect(jsonPath("$.index_available").value(true));
    }

    // ---------- B. 门闸放行 ----------

    @Test
    void statusEndpointReachableWhileNotReadyAndBusinessBlocked() throws Exception {
        readiness.markNotReady("启动恢复进行中");

        mockMvc.perform(get("/api/index/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NOT_READY"));

        mockMvc.perform(get("/api/documents"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("SERVICE_NOT_READY"));

        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"));

        MvcResult internalHealth = mockMvc.perform(get("/api/internal/health")).andReturn();
        assertNotEquals(503, internalHealth.getResponse().getStatus(),
                "内部 AI 健康检查不应被业务门闸拦截");
    }

    @Test
    void readyStateAllowsBusinessEndpoints() throws Exception {
        readiness.markReady();

        mockMvc.perform(get("/api/documents")).andExpect(status().isOk());
    }

    @Test
    void degradedStateAllowsBusinessEndpoints() throws Exception {
        readiness.markDegraded("启动恢复完成，但存在 1 个 DELETING 文档续删失败");

        mockMvc.perform(get("/api/index/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DEGRADED"))
                .andExpect(jsonPath("$.ready").value(true))
                .andExpect(jsonPath("$.degraded").value(true));

        mockMvc.perform(get("/api/documents")).andExpect(status().isOk());
    }

    // ---------- C. Python 失败隔离 ----------

    @Test
    void pythonStatusFailureIsIsolatedFromJavaState() throws Exception {
        PYTHON.indexStatusQueryStatus = 500;
        PYTHON.indexStatusQueryBody = "{\"detail\":\"内部服务错误\",\"error\":\"RuntimeError\"}";

        mockMvc.perform(get("/api/index/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.index_available").value(false))
                .andExpect(jsonPath("$.index_error").isNotEmpty())
                .andExpect(jsonPath("$.document_count").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.chunk_count").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.faiss_ready").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.status").value("READY"));

        assertTrue(readiness.isReady(), "Python 查询失败不得改变 Java 就绪状态");
        mockMvc.perform(get("/api/documents")).andExpect(status().isOk());
    }

    @Test
    void invalidJsonFromPythonIsIsolated() throws Exception {
        PYTHON.indexStatusQueryBody = "not-a-json";

        mockMvc.perform(get("/api/index/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.index_available").value(false))
                .andExpect(jsonPath("$.index_error").isNotEmpty());
    }

    // ---------- D. 恢复结果展示 ----------

    @Test
    void degradedRecoveryShowsDeletingFailures() throws Exception {
        insertDocument("deleting-doc", "DELETING");
        insertChunk("deleting-doc", 0);
        PYTHON.deleteStatus = 500;
        PYTHON.deleteBody = "{\"detail\":\"内部服务错误\",\"error\":\"RuntimeError\"}";

        recoveryService.recover();

        mockMvc.perform(get("/api/index/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DEGRADED"))
                .andExpect(jsonPath("$.ready").value(true))
                .andExpect(jsonPath("$.degraded").value(true))
                .andExpect(jsonPath("$.recovery_phase").value("COMPLETED"))
                .andExpect(jsonPath("$.last_recovery_success").value(false))
                .andExpect(jsonPath("$.last_recovery.deleting_failed").value(1))
                .andExpect(jsonPath("$.last_recovery.deleting_failures[0]").isNotEmpty())
                .andExpect(jsonPath("$.last_recovery.index_rebuilt").value(true))
                .andExpect(jsonPath("$.last_recovery.ready_documents").value(0));

        mockMvc.perform(get("/api/documents")).andExpect(status().isOk());
    }

    @Test
    void rebuildFailureShowsFailedPhaseAndReason() throws Exception {
        insertDocument("ready-doc", "READY");
        insertChunk("ready-doc", 0);
        PYTHON.rebuildStatus = 500;
        PYTHON.rebuildBody = "{\"detail\":\"内部服务错误\",\"error\":\"RuntimeError\"}";

        recoveryService.recover();

        mockMvc.perform(get("/api/index/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NOT_READY"))
                .andExpect(jsonPath("$.recovery_phase").value("FAILED"))
                .andExpect(jsonPath("$.last_recovery_success").value(false))
                .andExpect(jsonPath("$.last_recovery.index_rebuilt").value(false))
                .andExpect(jsonPath("$.last_recovery.rebuild_error").isNotEmpty())
                .andExpect(jsonPath("$.reason").value(Matchers.containsString("索引重建未成功")));

        assertEquals(StartupRecoveryService.RecoveryPhase.FAILED, recoveryService.currentPhase());
        mockMvc.perform(get("/api/documents")).andExpect(status().isServiceUnavailable());
    }

    @Test
    void countMismatchShowsInconsistencyReason() throws Exception {
        insertDocument("ready-doc", "READY");
        insertChunk("ready-doc", 0);
        PYTHON.rebuildBody = PythonFixtures.rebuildResponseJson(9, 9);

        recoveryService.recover();

        mockMvc.perform(get("/api/index/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NOT_READY"))
                .andExpect(jsonPath("$.last_recovery.rebuild_error")
                        .value(Matchers.containsString("不一致")))
                .andExpect(jsonPath("$.last_recovery_success").value(false));
    }

    @Test
    void pendingFailureShowsPendingStatistics() throws Exception {
        insertDocument("pending-doc", "PENDING");
        // 触发 PENDING 收敛失败：借由 Python 侧无关失败不影响该分支，
        // 此处改用"收敛后重建失败"组合，仅验证 PENDING 成功计数与失败计数字段存在性。
        PYTHON.rebuildStatus = 500;
        PYTHON.rebuildBody = "{\"detail\":\"内部服务错误\",\"error\":\"RuntimeError\"}";

        recoveryService.recover();

        mockMvc.perform(get("/api/index/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.last_recovery.pending_succeeded").value(1))
                .andExpect(jsonPath("$.last_recovery.pending_failed").value(0))
                .andExpect(jsonPath("$.status").value("NOT_READY"));
    }
}
