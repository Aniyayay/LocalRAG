package com.localrag.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.localrag.client.exception.InternalAiConnectTimeoutException;
import com.localrag.client.exception.InternalAiHttpException;
import com.localrag.client.exception.InternalAiInvalidResponseException;
import com.localrag.client.exception.InternalAiReadTimeoutException;
import com.localrag.service.ChatService;
import com.localrag.service.exception.ChatValidationException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * S5：{@link ChatController} 的 MVC 切片测试——上游异常与响应结构的映射。
 *
 * <p>用 Mock 的 {@link ChatService} 直接抛出各类 {@code InternalAi*Exception}，
 * 在<b>真实 DispatcherServlet + 既有 {@code @RestControllerAdvice}</b> 中验证状态码与响应体。
 * 这样覆盖了 HTTP 集成测试难以稳定复现的场景（尤其是连接超时：Spring 上下文的
 * {@code base-url} 固定，无法按用例切换目标地址）。</p>
 *
 * <p>切片中不含 {@code ReadinessState}，因此 {@code BusinessReadinessConfig} 因
 * {@code @ConditionalOnBean} 不注册，门闸不影响本类断言；门闸的真实行为由 PHASE 3 测试与
 * {@code ChatApiIntegrationTest} 覆盖。</p>
 */
@WebMvcTest(ChatController.class)
class ChatControllerExceptionMappingTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ChatService chatService;

    private final ObjectMapper json = new ObjectMapper();

    private JsonNode bodyOf(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private MvcResult postChat() throws Exception {
        return mockMvc.perform(post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"什么是 RAG？\"}")).andReturn();
    }

    // ---------- 上游异常 → 502 / 504 ----------

    @Test
    void connectTimeoutMapsTo504() throws Exception {
        when(chatService.ask(any())).thenThrow(
                new InternalAiConnectTimeoutException("连接内部 AI 服务超时", new RuntimeException("connect timed out")));

        MvcResult result = postChat();

        assertEquals(504, result.getResponse().getStatus());
        assertEquals("INTERNAL_AI_CONNECT_TIMEOUT", bodyOf(result).path("error").asText());
    }

    @Test
    void readTimeoutMapsTo504() throws Exception {
        when(chatService.ask(any())).thenThrow(
                new InternalAiReadTimeoutException("读取内部 AI 服务响应超时", new RuntimeException("read timed out")));

        MvcResult result = postChat();

        assertEquals(504, result.getResponse().getStatus());
        assertEquals("INTERNAL_AI_READ_TIMEOUT", bodyOf(result).path("error").asText());
    }

    @Test
    void httpErrorMapsTo502AndKeepsUpstreamStatus() throws Exception {
        when(chatService.ask(any())).thenThrow(
                new InternalAiHttpException(502, "内部 AI 服务返回 HTTP 502", new RuntimeException("ollama down")));

        MvcResult result = postChat();

        assertEquals(502, result.getResponse().getStatus());
        JsonNode body = bodyOf(result);
        assertEquals("INTERNAL_AI_HTTP_ERROR", body.path("error").asText());
        assertEquals(502, body.path("upstreamStatus").asInt());
    }

    @Test
    void invalidResponseMapsTo502() throws Exception {
        when(chatService.ask(any())).thenThrow(
                new InternalAiInvalidResponseException("内部 AI 服务问答响应缺少必要字段: refused"));

        MvcResult result = postChat();

        assertEquals(502, result.getResponse().getStatus());
        JsonNode body = bodyOf(result);
        assertEquals("INTERNAL_AI_INVALID_RESPONSE", body.path("error").asText());
        assertTrue(body.path("message").asText().contains("refused"));
    }

    // ---------- 参数校验 → 400 ----------

    @Test
    void validationErrorMapsTo400() throws Exception {
        when(chatService.ask(any())).thenThrow(new ChatValidationException("candidateK 必须大于或等于 topK"));

        MvcResult result = postChat();

        assertEquals(400, result.getResponse().getStatus());
        JsonNode body = bodyOf(result);
        assertEquals("VALIDATION_ERROR", body.path("error").asText());
        assertEquals("candidateK 必须大于或等于 topK", body.path("message").asText());
    }

    @Test
    void historyValidationErrorMapsTo400() throws Exception {
        when(chatService.history(any())).thenThrow(new ChatValidationException("conversationId 不合法"));

        MvcResult result = mockMvc.perform(
                get("/api/chat/conversations/{id}/messages", "bad.id")).andReturn();

        assertEquals(400, result.getResponse().getStatus());
        assertEquals("VALIDATION_ERROR", bodyOf(result).path("error").asText());
    }

    // ---------- 成功结果原样序列化 ----------

    @Test
    void successResultIsSerializedWithoutAlteration() throws Exception {
        ChatService.AnswerResult answer = new ChatService.AnswerResult(
                "conv-1",
                "检索增强生成是……",
                false,
                "qwen2.5:7b",
                List.of(new ChatService.ChatSource("doc-1:00001", "doc-1", "rag.txt", "txt",
                        1, 0, 0, 356, 0.253, "片段")),
                Map.of("top_k", 5, "candidate_k", 20, "hits", 1),
                false,
                "回答已生成，但消息历史保存失败",
                "PERSISTENCE_ERROR");
        when(chatService.ask(any())).thenReturn(answer);

        JsonNode body = bodyOf(postChat());

        assertEquals("conv-1", body.path("conversationId").asText());
        assertEquals("检索增强生成是……", body.path("answer").asText());
        assertFalse(body.path("refused").asBoolean());
        assertEquals("qwen2.5:7b", body.path("model").asText());
        assertEquals("doc-1:00001", body.path("sources").get(0).path("chunkId").asText());
        assertEquals(1, body.path("retrieval").path("hits").asInt());
        assertFalse(body.path("persisted").asBoolean());
        assertEquals("回答已生成，但消息历史保存失败", body.path("warning").asText());
        assertEquals("PERSISTENCE_ERROR", body.path("saveError").asText());
    }
}
