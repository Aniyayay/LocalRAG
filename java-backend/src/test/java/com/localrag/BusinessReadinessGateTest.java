package com.localrag;

import com.localrag.service.ReadinessState;
import com.localrag.support.MockPythonServer;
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
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 业务就绪门闸测试（真实 MVC 管道 + Mock Python 服务）。
 *
 * <p>验证：未就绪时业务入口统一返回 503 SERVICE_NOT_READY、健康检查仍可用、
 * 就绪后业务恢复、恢复失败后门闸保持关闭。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
class BusinessReadinessGateTest {

    private static final MockPythonServer PYTHON;
    private static final Path DB_PATH;
    private static final Path STORAGE_PATH;

    static {
        try {
            PYTHON = new MockPythonServer();
            STORAGE_PATH = Files.createDirectories(
                    Path.of(".tmp", "phase-3-c-4-5-b", "test-docs", UUID.randomUUID().toString()));
            DB_PATH = Files.createDirectories(
                    Path.of(".tmp", "phase-3-c-4-5-b", "test-db-gate", UUID.randomUUID().toString()))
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
    private ReadinessState readiness;

    @BeforeEach
    void reset() {
        PYTHON.reset();
    }

    @Test
    void readinessStartsClosedWithInitialReason() {
        ReadinessState fresh = new ReadinessState();

        assertFalse(fresh.isReady());
        assertFalse(fresh.isDegraded());
        assertEquals("启动恢复未完成", fresh.reason());
    }

    @Test
    void notReadyBlocksDocumentEndpoints() throws Exception {
        readiness.markNotReady("启动恢复进行中");

        mockMvc.perform(get("/api/documents"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("SERVICE_NOT_READY"))
                .andExpect(jsonPath("$.message").value("启动恢复进行中"));

        mockMvc.perform(get("/api/documents/{id}", "any"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("SERVICE_NOT_READY"));

        mockMvc.perform(delete("/api/documents/{id}", "any"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("SERVICE_NOT_READY"));
    }

    @Test
    void notReadyBlocksUpload() throws Exception {
        readiness.markNotReady("启动恢复进行中");
        MockMultipartFile file = new MockMultipartFile("file", "a.txt", "text/plain",
                "内容".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/documents").file(file))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("SERVICE_NOT_READY"));
    }

    @Test
    void healthEndpointsRemainReachableWhileNotReady() throws Exception {
        readiness.markNotReady("启动恢复进行中");

        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(jsonPath("$.service").value("localrag-backend"));

        // /api/internal/health 不被门闸拦截（其状态由 Python 服务决定，此处只断言不是 503）
        MvcResult internalHealth = mockMvc.perform(get("/api/internal/health")).andReturn();
        assertNotEquals(503, internalHealth.getResponse().getStatus(),
                "内部 AI 健康检查不应被业务门闸拦截");
    }

    @Test
    void businessEndpointsAvailableAfterRecoverySucceeds() throws Exception {
        readiness.markReady();
        MockMultipartFile file = new MockMultipartFile("file", "a.txt", "text/plain",
                "第一句。第二句。".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(get("/api/documents"))
                .andExpect(status().isOk());

        mockMvc.perform(multipart("/api/documents").file(file))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("READY"));
    }

    @Test
    void failedRecoveryKeepsGateClosed() throws Exception {
        readiness.markNotReady("启动恢复失败：索引重建未成功（调用内部 AI 服务失败）");

        mockMvc.perform(get("/api/documents"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value(
                        "启动恢复失败：索引重建未成功（调用内部 AI 服务失败）"));
        assertFalse(readiness.isReady());
    }

    @Test
    void degradedStateStillAllowsBusiness() throws Exception {
        readiness.markDegraded("启动恢复完成，但存在 1 个 DELETING 文档续删失败");

        mockMvc.perform(get("/api/documents"))
                .andExpect(status().isOk());
        assertTrue(readiness.isReady());
        assertTrue(readiness.isDegraded());
    }
}
