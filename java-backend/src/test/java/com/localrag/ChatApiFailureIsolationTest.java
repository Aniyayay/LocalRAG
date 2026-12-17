package com.localrag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.localrag.repository.ChatMessageRepository;
import com.localrag.service.ReadinessState;
import com.localrag.support.MockPythonServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * S5：持久化失败降级与"失败不落库"的 HTTP 层验证。
 *
 * <p>本类把 {@link ChatMessageRepository} 替换为 Mock（{@link MockitoBean}），因此可以：
 * <ul>
 *   <li>精确制造 SQLite 写入失败（S4 已用真实 SQLite 证明过事务回滚，这里只需要
 *       "Repository 抛异常"这一事实），验证 HTTP 层仍返回 200 + {@code persisted=false}；</li>
 *   <li>用 {@code verify(never())} 证明"参数校验失败 / 上游失败时完全不触碰 Repository"，
 *       这一点用真实数据库无法直接观测。</li>
 * </ul>
 *
 * <p>真实事务回滚证据见 S4 的 {@code ChatMessageRepositoryTransactionTest}。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
class ChatApiFailureIsolationTest {

    private static final String WARNING_TEXT = "回答已生成，但消息历史保存失败";

    private static final MockPythonServer PYTHON;
    private static final Path DB_PATH;

    static {
        try {
            PYTHON = new MockPythonServer();
            DB_PATH = Files.createDirectories(
                    Path.of(".tmp", "phase-4-1-a-s5", "test-db-failure", UUID.randomUUID().toString()))
                    .resolve("localrag.db");
        } catch (IOException e) {
            throw new IllegalStateException("初始化测试环境失败", e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("localrag.database.path", () -> DB_PATH.toString());
        registry.add("localrag.internal-ai.base-url", () -> PYTHON.baseUrl());
    }

    @AfterAll
    static void shutdown() {
        PYTHON.close();
    }

    @MockitoBean
    private ChatMessageRepository chatMessageRepository;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ReadinessState readiness;

    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void reset() {
        PYTHON.reset();
        when(chatMessageRepository.findByConversationId(any())).thenReturn(List.of());
        assertTrue(readiness.isReady(), "启动恢复未就绪，无法验证问答接口: " + readiness.reason());
    }

    private MvcResult postChat(String body) throws Exception {
        return mockMvc.perform(post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)).andReturn();
    }

    private JsonNode bodyOf(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    // ---------- 持久化失败降级 ----------

    @Test
    void persistenceFailureReturns200WithAnswerAndWarning() throws Exception {
        doThrow(new DataIntegrityViolationException("NOT NULL constraint failed: chat_messages.content"))
                .when(chatMessageRepository).insertPair(any(), any());

        MvcResult result = postChat("{\"question\":\"什么是 RAG？\",\"conversationId\":\"conv-p\"}");

        assertEquals(200, result.getResponse().getStatus(), "SQLite 保存失败不得把成功回答变成错误响应");
        JsonNode body = bodyOf(result);
        assertEquals("conv-p", body.path("conversationId").asText());
        assertFalse(body.path("answer").asText().isEmpty(), "已经生成的回答不得被丢弃");
        assertEquals(1, body.path("sources").size(), "来源照常返回");
        assertFalse(body.path("persisted").asBoolean());
        assertEquals(WARNING_TEXT, body.path("warning").asText());
        assertEquals("PERSISTENCE_ERROR", body.path("saveError").asText());
        verify(chatMessageRepository).insertPair(any(), any());
    }

    @Test
    void persistenceFailureDoesNotExposeFabricatedMessageIds() throws Exception {
        doThrow(new DataIntegrityViolationException("disk I/O error"))
                .when(chatMessageRepository).insertPair(any(), any());

        JsonNode body = bodyOf(postChat("{\"question\":\"什么是 RAG？\",\"conversationId\":\"conv-p2\"}"));

        // 没有真实落库就不允许出现任何"消息 ID"字段
        assertFalse(body.has("messageId"), "未保存时不得返回消息 ID");
        assertFalse(body.has("id"), "未保存时不得返回消息 ID");
        assertFalse(body.path("persisted").asBoolean());
        assertFalse(body.path("warning").asText().isEmpty(), "必须明确告知未保存");
    }

    // ---------- 失败路径不触碰 Repository ----------

    @Test
    void invalidRequestNeverWritesRepository() throws Exception {
        MvcResult result = postChat("{\"question\":\"   \",\"conversationId\":\"conv-1\"}");

        assertEquals(400, result.getResponse().getStatus());
        assertEquals("问题不能为空", bodyOf(result).path("message").asText());
        verify(chatMessageRepository, never()).insertPair(any(), any());
    }

    @Test
    void pythonFailureNeverWritesRepository() throws Exception {
        PYTHON.ragAnswerStatus = 502;
        PYTHON.ragAnswerBody = "{\"detail\":\"ollama unreachable\"}";

        MvcResult result = postChat("{\"question\":\"什么是 RAG？\",\"conversationId\":\"conv-1\"}");

        assertEquals(502, result.getResponse().getStatus());
        assertEquals("INTERNAL_AI_HTTP_ERROR", bodyOf(result).path("error").asText());
        verify(chatMessageRepository, never()).insertPair(any(), any());
    }

    @Test
    void historyInvalidConversationIdNeverQueriesRepository() throws Exception {
        MvcResult result = mockMvc.perform(
                get("/api/chat/conversations/{id}/messages", "bad.id")).andReturn();

        assertEquals(400, result.getResponse().getStatus());
        assertEquals("VALIDATION_ERROR", bodyOf(result).path("error").asText());
        verify(chatMessageRepository, never()).findByConversationId(any());
    }
}
