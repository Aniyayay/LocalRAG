package com.localrag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.localrag.service.ReadinessState;
import com.localrag.support.MockPythonServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * S5：问答 HTTP 接口集成测试（完整 Spring Boot 上下文 + MockMvc + 临时 SQLite + Mock Python 桩）。
 *
 * <p><b>真实参与的部分</b>：Controller → ChatService → ChatRequestValidator → InternalAiClient
 * （真实 RestClient/HTTP 调用）→ 真实 SQLite（独立临时库）→ 异常处理器 → JSON 序列化。</p>
 *
 * <p><b>被替身的部分</b>：Python 内部服务（{@link MockPythonServer} 的 {@code /internal/rag/answer} 桩）。
 * 因此本类证明的是"Java 对外契约 + Java 内部全链路"，<b>不是</b>与真实 Python/Ollama 的端到端联调
 * （真实 Python 实现属 PHASE 4.2）。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
class ChatApiIntegrationTest {

    private static final String REFUSAL_TEXT = "未检索到相关资料，无法根据当前知识库回答该问题。";

    private static final MockPythonServer PYTHON;
    private static final Path DB_PATH;

    static {
        try {
            PYTHON = new MockPythonServer();
            DB_PATH = Files.createDirectories(
                    Path.of(".tmp", "phase-4-1-a-s5", "test-db", UUID.randomUUID().toString()))
                    .resolve("localrag.db");
        } catch (IOException e) {
            throw new IllegalStateException("初始化测试环境失败", e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("localrag.database.path", () -> DB_PATH.toString());
        registry.add("localrag.internal-ai.base-url", () -> PYTHON.baseUrl());
        // 读超时缩短到 1s：正常用例响应是毫秒级不受影响，超时用例可在 HTTP 层真实触发 504
        registry.add("localrag.internal-ai.read-timeout", () -> "1s");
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

    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void reset() {
        PYTHON.reset();
        jdbcTemplate.update("DELETE FROM chat_messages");
        // 业务门闸（PHASE 3）要求就绪才放行 /api/**：启动恢复对桩服务成功后才可验证问答接口
        assertTrue(readiness.isReady(), "启动恢复未就绪，无法验证问答接口: " + readiness.reason());
    }

    // ---------- 工具 ----------

    private static String requestJson(String question, String conversationId,
                                      Integer topK, Integer candidateK) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        if (question != null) {
            body.put("question", question);
        }
        if (conversationId != null) {
            body.put("conversationId", conversationId);
        }
        if (topK != null) {
            body.put("topK", topK);
        }
        if (candidateK != null) {
            body.put("candidateK", candidateK);
        }
        return new ObjectMapper().writeValueAsString(body);
    }

    private MvcResult postChat(String body) throws Exception {
        return mockMvc.perform(post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)).andReturn();
    }

    private MvcResult getHistory(String conversationId) throws Exception {
        return mockMvc.perform(get("/api/chat/conversations/{id}/messages", conversationId)).andReturn();
    }

    private JsonNode bodyOf(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private List<Map<String, Object>> chatRows() {
        return jdbcTemplate.queryForList("SELECT * FROM chat_messages ORDER BY id");
    }

    private static String refusedJson() {
        return "{\"answer\":\"" + REFUSAL_TEXT + "\",\"refused\":true,\"model\":\"qwen2.5:7b\","
                + "\"sources\":[],\"retrieval\":{\"top_k\":5,\"candidate_k\":20,\"hits\":0}}";
    }

    // ---------- POST：成功路径 ----------

    @Test
    void validRequestReturnsFullResponseAndPersistsPair() throws Exception {
        MvcResult result = postChat(requestJson("什么是 RAG？", "conv-1", 3, 8));

        assertEquals(200, result.getResponse().getStatus());
        JsonNode body = bodyOf(result);
        assertEquals("conv-1", body.path("conversationId").asText());
        assertFalse(body.path("answer").asText().isEmpty(), "answer 不得为空");
        assertFalse(body.path("refused").asBoolean());
        assertEquals("qwen2.5:7b", body.path("model").asText());
        assertEquals(1, body.path("sources").size());
        assertEquals("doc-1:00001", body.path("sources").get(0).path("chunkId").asText());
        assertEquals("doc-1", body.path("sources").get(0).path("documentId").asText());
        assertEquals("rag.txt", body.path("sources").get(0).path("sourceFile").asText());
        assertEquals("txt", body.path("sources").get(0).path("sourceType").asText());
        assertEquals(1, body.path("sources").get(0).path("pageNumber").asInt());
        assertEquals(0, body.path("sources").get(0).path("chunkIndex").asInt());
        assertEquals(0, body.path("sources").get(0).path("startOffset").asInt());
        assertEquals(356, body.path("sources").get(0).path("endOffset").asInt());
        assertEquals(0.253, body.path("sources").get(0).path("score").asDouble(), 1e-9);
        assertEquals(5, body.path("retrieval").path("top_k").asInt());
        assertEquals(20, body.path("retrieval").path("candidate_k").asInt());
        assertTrue(body.path("persisted").asBoolean());
        assertTrue(body.has("warning") && body.get("warning").isNull(), "保存成功时 warning 必须为 null");
        assertTrue(body.has("saveError") && body.get("saveError").isNull(), "保存成功时 saveError 必须为 null");

        // 发往 Python 的请求：question + top_k + candidate_k，且不含会话标识
        JsonNode sent = json.readTree(PYTHON.lastRagAnswerJson);
        assertEquals("什么是 RAG？", sent.path("question").asText());
        assertEquals(3, sent.path("top_k").asInt());
        assertEquals(8, sent.path("candidate_k").asInt());
        assertFalse(PYTHON.lastRagAnswerJson.contains("conversation"), "会话标识不得进入内部服务请求");

        // 数据库：同一会话、成对写入
        List<Map<String, Object>> rows = chatRows();
        assertEquals(2, rows.size());
        assertEquals("user", rows.get(0).get("role"));
        assertEquals("assistant", rows.get(1).get("role"));
        assertEquals("conv-1", rows.get(0).get("conversation_id"));
        assertEquals("conv-1", rows.get(1).get("conversation_id"));
        assertEquals("什么是 RAG？", rows.get(0).get("content"));
        assertEquals(body.path("answer").asText(), rows.get(1).get("content"));
        assertNull(rows.get(0).get("sources"));
        assertTrue(String.valueOf(rows.get(1).get("sources")).contains("doc-1:00001"));
    }

    @Test
    void missingConversationIdGeneratesUuidAndUsesItEverywhere() throws Exception {
        MvcResult result = postChat(requestJson("什么是 RAG？", null, null, null));

        assertEquals(200, result.getResponse().getStatus());
        String conversationId = bodyOf(result).path("conversationId").asText();
        assertTrue(conversationId.matches("[A-Za-z0-9_-]{32}"),
                "生成的会话标识必须是 32 位无连字符 UUID: " + conversationId);

        List<Map<String, Object>> rows = chatRows();
        assertEquals(2, rows.size());
        assertEquals(conversationId, rows.get(0).get("conversation_id"));
        assertEquals(conversationId, rows.get(1).get("conversation_id"));
    }

    @Test
    void paddedConversationIdIsNormalizedAtHttpLayer() throws Exception {
        MvcResult result = postChat(requestJson("什么是 RAG？", "  conv-2  ", null, null));

        assertEquals(200, result.getResponse().getStatus());
        assertEquals("conv-2", bodyOf(result).path("conversationId").asText());
        for (Map<String, Object> row : chatRows()) {
            assertEquals("conv-2", row.get("conversation_id"), "持久化必须使用规范化后的会话标识");
        }
    }

    @Test
    void paddedQuestionIsStrippedForPythonAndStorage() throws Exception {
        MvcResult result = postChat(requestJson("   什么是 RAG？  ", "conv-3", null, null));

        assertEquals(200, result.getResponse().getStatus());
        assertEquals("什么是 RAG？", json.readTree(PYTHON.lastRagAnswerJson).path("question").asText());
        assertEquals("什么是 RAG？", chatRows().get(0).get("content"));
    }

    @Test
    void refusedAnswerReturns200AndIsPersisted() throws Exception {
        PYTHON.ragAnswerBody = refusedJson();

        MvcResult result = postChat(requestJson("本地知识库里没有的问题", "conv-refuse", null, null));

        assertEquals(200, result.getResponse().getStatus());
        JsonNode body = bodyOf(result);
        assertTrue(body.path("refused").asBoolean(), "拒答是正常业务响应，不得转成 HTTP 错误");
        assertEquals(REFUSAL_TEXT, body.path("answer").asText());
        assertEquals(0, body.path("sources").size());
        assertTrue(body.path("persisted").asBoolean(), "refused 回答同样成对落库");

        List<Map<String, Object>> rows = chatRows();
        assertEquals(2, rows.size());
        assertEquals(REFUSAL_TEXT, rows.get(1).get("content"));
        assertEquals("[]", rows.get(1).get("sources"));
    }

    @Test
    void nullSourceFieldsStayNullInsteadOfZero() throws Exception {
        PYTHON.ragAnswerBody = "{\"answer\":\"部分字段回答\",\"refused\":false,\"model\":\"qwen2.5:7b\","
                + "\"sources\":[{\"chunk_id\":\"doc-9:00000\",\"source_file\":\"x.txt\",\"source_type\":\"txt\"}],"
                + "\"retrieval\":{\"top_k\":5,\"candidate_k\":20,\"hits\":1}}";

        JsonNode source = bodyOf(postChat(requestJson("问题", "conv-partial", null, null)))
                .path("sources").get(0);

        assertEquals("doc-9:00000", source.path("chunkId").asText());
        assertTrue(source.get("documentId").isNull(), "缺失的 documentId 必须为 null");
        assertTrue(source.get("pageNumber").isNull(), "缺失的 pageNumber 必须为 null，不能变成 0");
        assertTrue(source.get("chunkIndex").isNull());
        assertTrue(source.get("startOffset").isNull());
        assertTrue(source.get("endOffset").isNull());
        assertTrue(source.get("score").isNull(), "缺失的 score 必须为 null，不能变成 0.0");
        assertTrue(source.get("snippet").isNull());
    }

    // ---------- POST：参数校验 400 ----------

    @Test
    void missingQuestionReturns400WithoutCallingPythonOrDb() throws Exception {
        MvcResult result = postChat("{}");

        assertEquals(400, result.getResponse().getStatus());
        JsonNode body = bodyOf(result);
        assertEquals("VALIDATION_ERROR", body.path("error").asText());
        assertEquals("问题不能为空", body.path("message").asText());
        assertEquals(0, PYTHON.ragAnswerRequests.get(), "校验失败不得调用 Python");
        assertEquals(0, chatRows().size(), "校验失败不得写消息");
    }

    @Test
    void emptyRequestBodyReturns400() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)).andReturn();

        assertEquals(400, result.getResponse().getStatus());
        assertEquals("VALIDATION_ERROR", bodyOf(result).path("error").asText());
        assertEquals(0, PYTHON.ragAnswerRequests.get());
        assertEquals(0, chatRows().size());
    }

    @Test
    void blankQuestionReturns400() throws Exception {
        MvcResult result = postChat(requestJson("   \t\n ", "conv-1", null, null));

        assertEquals(400, result.getResponse().getStatus());
        assertEquals("问题不能为空", bodyOf(result).path("message").asText());
        assertEquals(0, PYTHON.ragAnswerRequests.get());
        assertEquals(0, chatRows().size());
    }

    @Test
    void invalidConversationIdReturns400() throws Exception {
        MvcResult result = postChat(requestJson("什么是 RAG？", "bad id!", null, null));

        assertEquals(400, result.getResponse().getStatus());
        JsonNode body = bodyOf(result);
        assertEquals("VALIDATION_ERROR", body.path("error").asText());
        assertEquals("conversationId 不合法", body.path("message").asText());
        assertEquals(0, PYTHON.ragAnswerRequests.get());
        assertEquals(0, chatRows().size());
    }

    @Test
    void topKOutOfRangeReturns400() throws Exception {
        MvcResult result = postChat(requestJson("什么是 RAG？", "conv-1", 21, null));

        assertEquals(400, result.getResponse().getStatus());
        assertEquals("topK 必须在 1~20 之间", bodyOf(result).path("message").asText());
        assertEquals(0, PYTHON.ragAnswerRequests.get());
        assertEquals(0, chatRows().size());
    }

    @Test
    void candidateKOutOfRangeReturns400() throws Exception {
        MvcResult result = postChat(requestJson("什么是 RAG？", "conv-1", 5, 101));

        assertEquals(400, result.getResponse().getStatus());
        assertEquals("candidateK 必须在 1~100 之间", bodyOf(result).path("message").asText());
        assertEquals(0, PYTHON.ragAnswerRequests.get());
        assertEquals(0, chatRows().size());
    }

    @Test
    void candidateKSmallerThanTopKReturns400() throws Exception {
        MvcResult result = postChat(requestJson("什么是 RAG？", "conv-1", 10, 5));

        assertEquals(400, result.getResponse().getStatus());
        assertEquals("candidateK 必须大于或等于 topK", bodyOf(result).path("message").asText());
        assertEquals(0, PYTHON.ragAnswerRequests.get());
        assertEquals(0, chatRows().size());
    }

    // ---------- POST：上游失败 ----------

    @Test
    void pythonHttpErrorReturns502WithUpstreamStatusAndWritesNothing() throws Exception {
        PYTHON.ragAnswerStatus = 500;
        PYTHON.ragAnswerBody = "{\"detail\":\"ollama down\"}";

        MvcResult result = postChat(requestJson("什么是 RAG？", "conv-1", null, null));

        assertEquals(502, result.getResponse().getStatus());
        JsonNode body = bodyOf(result);
        assertEquals("INTERNAL_AI_HTTP_ERROR", body.path("error").asText());
        assertEquals(500, body.path("upstreamStatus").asInt());
        assertEquals(0, chatRows().size(), "Python 调用失败不得写入本轮消息");
    }

    @Test
    void pythonInvalidJsonReturns502() throws Exception {
        PYTHON.ragAnswerBody = "{not-json";

        MvcResult result = postChat(requestJson("什么是 RAG？", "conv-1", null, null));

        assertEquals(502, result.getResponse().getStatus());
        assertEquals("INTERNAL_AI_INVALID_RESPONSE", bodyOf(result).path("error").asText());
        assertEquals(0, chatRows().size());
    }

    @Test
    void pythonEmptyBodyReturns502() throws Exception {
        PYTHON.ragAnswerBody = "";

        MvcResult result = postChat(requestJson("什么是 RAG？", "conv-1", null, null));

        assertEquals(502, result.getResponse().getStatus());
        assertEquals("INTERNAL_AI_INVALID_RESPONSE", bodyOf(result).path("error").asText());
        assertEquals(0, chatRows().size());
    }

    @Test
    void pythonMissingRequiredFieldReturns502() throws Exception {
        // 缺 refused 字段：结构不完整的响应不得被当成成功
        PYTHON.ragAnswerBody = "{\"answer\":\"回答\",\"model\":\"qwen2.5:7b\",\"sources\":[]}";

        MvcResult result = postChat(requestJson("什么是 RAG？", "conv-1", null, null));

        assertEquals(502, result.getResponse().getStatus());
        JsonNode body = bodyOf(result);
        assertEquals("INTERNAL_AI_INVALID_RESPONSE", body.path("error").asText());
        assertTrue(body.path("message").asText().contains("refused"), "错误消息应指出缺失字段");
        assertEquals(0, chatRows().size());
    }

    @Test
    void pythonReadTimeoutReturns504AndWritesNothing() throws Exception {
        // 桩服务延迟 1500ms，读超时配置为 1s → 真实触发读超时
        PYTHON.ragAnswerDelayMs = 1500;

        MvcResult result = postChat(requestJson("什么是 RAG？", "conv-timeout", null, null));

        assertEquals(504, result.getResponse().getStatus());
        assertEquals("INTERNAL_AI_READ_TIMEOUT", bodyOf(result).path("error").asText());
        assertEquals(0, chatRows().size(), "读取超时不得写入本轮消息");
    }

    // ---------- GET：历史查询 ----------

    @Test
    void historyReturnsMessagesInIdOrder() throws Exception {
        postChat(requestJson("第一问", "conv-h", null, null));
        postChat(requestJson("第二问", "conv-h", null, null));

        MvcResult result = getHistory("conv-h");

        assertEquals(200, result.getResponse().getStatus());
        JsonNode messages = bodyOf(result);
        assertEquals(4, messages.size());
        assertEquals("user", messages.get(0).path("role").asText());
        assertEquals("第一问", messages.get(0).path("content").asText());
        assertEquals("assistant", messages.get(1).path("role").asText());
        assertEquals("user", messages.get(2).path("role").asText());
        assertEquals("第二问", messages.get(2).path("content").asText());
        for (int i = 1; i < messages.size(); i++) {
            assertTrue(messages.get(i).path("id").asLong() > messages.get(i - 1).path("id").asLong(),
                    "历史消息必须按 id 升序");
        }
        assertTrue(messages.get(1).path("sources").isArray());
        assertEquals("doc-1:00001", messages.get(1).path("sources").get(0).path("chunkId").asText());
    }

    @Test
    void historyUnknownConversationReturnsEmptyArray() throws Exception {
        MvcResult result = getHistory("conv-unknown");

        assertEquals(200, result.getResponse().getStatus());
        JsonNode messages = bodyOf(result);
        assertTrue(messages.isArray());
        assertEquals(0, messages.size());
    }

    @Test
    void historyInvalidConversationIdReturns400() throws Exception {
        MvcResult result = getHistory("bad.id");

        assertEquals(400, result.getResponse().getStatus());
        JsonNode body = bodyOf(result);
        assertEquals("VALIDATION_ERROR", body.path("error").asText());
        assertEquals("conversationId 不合法", body.path("message").asText());
    }

    @Test
    void corruptSourcesDegradesToEmptyArrayWithoutFailingHistory() throws Exception {
        jdbcTemplate.update("INSERT INTO chat_messages (conversation_id, role, content, sources, created_at) "
                + "VALUES ('conv-c', 'user', '问题', NULL, '2026-12-09T10:00:00Z')");
        jdbcTemplate.update("INSERT INTO chat_messages (conversation_id, role, content, sources, created_at) "
                + "VALUES ('conv-c', 'assistant', '回答', '{broken', '2026-12-09T10:00:01Z')");
        jdbcTemplate.update("INSERT INTO chat_messages (conversation_id, role, content, sources, created_at) "
                + "VALUES ('conv-c', 'user', '追问', NULL, '2026-12-09T10:00:02Z')");

        MvcResult result = getHistory("conv-c");

        assertEquals(200, result.getResponse().getStatus());
        JsonNode messages = bodyOf(result);
        assertEquals(3, messages.size(), "单条 sources 损坏不得导致整次历史查询失败");
        assertEquals(0, messages.get(1).path("sources").size(), "损坏的 sources 必须降级为 []");
        assertEquals(0, messages.get(0).path("sources").size());
    }

    @Test
    void sourcesAndAnswerRoundTripBetweenPostAndHistory() throws Exception {
        JsonNode created = bodyOf(postChat(requestJson("什么是 RAG？", "conv-r", null, null)));

        JsonNode history = bodyOf(getHistory("conv-r"));

        assertEquals(2, history.size());
        assertEquals(created.path("answer").asText(), history.get(1).path("content").asText());
        assertEquals(created.path("sources"), history.get(1).path("sources"),
                "实时响应与历史回读的来源记录必须一致");
    }
}
