package com.localrag.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.localrag.client.InternalAiClient;
import com.localrag.client.RagAnswerRequest;
import com.localrag.client.RagAnswerResponse;
import com.localrag.client.RagSource;
import com.localrag.client.exception.InternalAiConnectionException;
import com.localrag.client.exception.InternalAiHttpException;
import com.localrag.client.exception.InternalAiReadTimeoutException;
import com.localrag.model.ChatMessageRecord;
import com.localrag.repository.ChatMessageRepository;
import com.localrag.service.exception.ChatValidationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * S4：问答业务层单元测试（真实 {@link ChatRequestValidator} + 真实 {@code ObjectMapper}，
 * Mock 掉 Python Client 与消息 Repository；不启动 Spring 上下文、不访问网络与数据库）。
 *
 * <p>覆盖：A 参数校验与调用隔离、B Python 调用契约、C 成对持久化与降级语义、
 * D 历史查询（规范化、排序透传、sources 降级）、E question strip 决策。</p>
 */
class ChatServiceTest {

    private static final String WARNING = "回答已生成，但消息历史保存失败";

    private final ChatRequestValidator validator = new ChatRequestValidator();
    private final ObjectMapper objectMapper = new ObjectMapper();

    private InternalAiClient aiClient;
    private ChatMessageRepository messages;
    private ChatService chatService;

    @BeforeEach
    void setUp() {
        aiClient = mock(InternalAiClient.class);
        messages = mock(ChatMessageRepository.class);
        chatService = new ChatService(validator, aiClient, messages, objectMapper);
    }

    // ---------- 夹具 ----------

    private static ChatService.ChatRequest request(String question, String conversationId,
                                                   Integer topK, Integer candidateK) {
        return new ChatService.ChatRequest(question, conversationId, topK, candidateK);
    }

    private static RagSource source(String chunkId) {
        return new RagSource(chunkId, "doc-1", "a.pdf", "pdf", 2, 7, 100, 356, 0.253, "相关片段");
    }

    private static RagAnswerResponse response(String answer, boolean refused, List<RagSource> sources) {
        return new RagAnswerResponse(answer, refused, "qwen2.5:7b", sources,
                Map.of("top_k", 5, "candidate_k", 20));
    }

    private void givenAnswer(RagAnswerResponse response) {
        when(aiClient.answerQuestion(any())).thenReturn(response);
    }

    private RagAnswerRequest capturePythonRequest() {
        ArgumentCaptor<RagAnswerRequest> captor = ArgumentCaptor.forClass(RagAnswerRequest.class);
        verify(aiClient).answerQuestion(captor.capture());
        return captor.getValue();
    }

    private ChatMessageRecord[] capturePair() {
        ArgumentCaptor<ChatMessageRecord> user = ArgumentCaptor.forClass(ChatMessageRecord.class);
        ArgumentCaptor<ChatMessageRecord> assistant = ArgumentCaptor.forClass(ChatMessageRecord.class);
        verify(messages).insertPair(user.capture(), assistant.capture());
        return new ChatMessageRecord[]{user.getValue(), assistant.getValue()};
    }

    private static String repeat(char ch, int count) {
        return String.valueOf(ch).repeat(count);
    }

    // ---------- A. 参数校验与调用隔离 ----------

    @Test
    void nullQuestionRejectedWithoutCallingPythonOrRepository() {
        ChatValidationException ex = assertThrows(ChatValidationException.class,
                () -> chatService.ask(request(null, null, null, null)));

        assertEquals("问题不能为空", ex.getMessage());
        verifyNoInteractions(aiClient, messages);
    }

    @Test
    void blankQuestionRejectedWithoutCallingPythonOrRepository() {
        ChatValidationException ex = assertThrows(ChatValidationException.class,
                () -> chatService.ask(request("   \t\n ", null, null, null)));

        assertEquals("问题不能为空", ex.getMessage());
        verifyNoInteractions(aiClient, messages);
    }

    @Test
    void tooLongQuestionRejectedWithoutCallingPython() {
        ChatValidationException ex = assertThrows(ChatValidationException.class,
                () -> chatService.ask(request(repeat('问', 1001), null, null, null)));

        assertEquals("问题长度不能超过 1000 个字符", ex.getMessage());
        verifyNoInteractions(aiClient, messages);
    }

    @Test
    void invalidConversationIdRejectedWithoutCallingPython() {
        ChatValidationException ex = assertThrows(ChatValidationException.class,
                () -> chatService.ask(request("什么是 RAG？", "bad id!", null, null)));

        assertEquals("conversationId 不合法", ex.getMessage());
        verifyNoInteractions(aiClient, messages);
    }

    @Test
    void blankConversationIdIsRejectedNotTreatedAsMissing() {
        ChatValidationException ex = assertThrows(ChatValidationException.class,
                () -> chatService.ask(request("什么是 RAG？", "    ", null, null)));

        // 显式空白不等于"未提供"：不得静默生成新会话
        assertEquals("conversationId 不能为空", ex.getMessage());
        verifyNoInteractions(aiClient, messages);
    }

    @Test
    void invalidTopKRejectedWithoutCallingPython() {
        ChatValidationException ex = assertThrows(ChatValidationException.class,
                () -> chatService.ask(request("什么是 RAG？", null, 21, null)));

        assertEquals("topK 必须在 1~20 之间", ex.getMessage());
        verifyNoInteractions(aiClient, messages);
    }

    @Test
    void invalidCandidateKRejectedWithoutCallingPython() {
        ChatValidationException ex = assertThrows(ChatValidationException.class,
                () -> chatService.ask(request("什么是 RAG？", null, 5, 4)));

        assertEquals("candidateK 必须大于或等于 topK", ex.getMessage());

        ChatValidationException over = assertThrows(ChatValidationException.class,
                () -> chatService.ask(request("什么是 RAG？", null, 5, 101)));
        assertEquals("candidateK 必须在 1~100 之间", over.getMessage());

        verifyNoInteractions(aiClient, messages);
    }

    @Test
    void firstValidationErrorWinsInFrozenOrder() {
        // question → conversationId → topK → candidateK：question 非法时不校验后续参数
        ChatValidationException ex = assertThrows(ChatValidationException.class,
                () -> chatService.ask(request(null, "bad id!", 99, 1)));

        assertEquals("问题不能为空", ex.getMessage());
        verifyNoInteractions(aiClient, messages);
    }

    @Test
    void validationFailureNeverTouchesRepository() {
        assertThrows(ChatValidationException.class,
                () -> chatService.ask(request("什么是 RAG？", null, 0, null)));

        verify(messages, never()).insertPair(any(), any());
        verify(messages, never()).findByConversationId(any());
    }

    @Test
    void missingConversationIdGenerates32CharHyphenlessUuid() {
        givenAnswer(response("回答", false, List.of()));

        ChatService.AnswerResult result = chatService.ask(request("什么是 RAG？", null, null, null));

        String generated = result.conversationId();
        assertNotNull(generated);
        assertEquals(32, generated.length());
        assertFalse(generated.contains("-"), "生成的会话标识不得包含连字符: " + generated);
        assertTrue(generated.matches("[A-Za-z0-9_-]{32}"), "生成的会话标识必须满足冻结字符集: " + generated);

        ChatMessageRecord[] pair = capturePair();
        assertEquals(generated, pair[0].conversationId());
        assertEquals(generated, pair[1].conversationId());
    }

    @Test
    void generatedConversationIdDiffersBetweenCalls() {
        givenAnswer(response("回答", false, List.of()));

        String first = chatService.ask(request("问题一", null, null, null)).conversationId();
        String second = chatService.ask(request("问题二", null, null, null)).conversationId();

        assertFalse(first.equals(second), "两次新会话必须生成不同的会话标识");
    }

    @Test
    void paddedConversationIdIsNormalizedForResponseAndPersistence() {
        givenAnswer(response("回答", false, List.of()));

        ChatService.AnswerResult result =
                chatService.ask(request("什么是 RAG？", "  conv-1  ", null, null));

        assertEquals("conv-1", result.conversationId());
        ChatMessageRecord[] pair = capturePair();
        // 持久化必须使用规范化值，而不是用户传来的原始值
        assertEquals("conv-1", pair[0].conversationId());
        assertEquals("conv-1", pair[1].conversationId());
    }

    // ---------- B. Python Client 调用 ----------

    @Test
    void pythonReceivesStrippedQuestionAndValidatedRetrievalParams() throws Exception {
        givenAnswer(response("回答", false, List.of()));

        chatService.ask(request("   什么是 RAG？  ", "conv-1", 3, 8));

        RagAnswerRequest sent = capturePythonRequest();
        assertEquals("什么是 RAG？", sent.question());
        assertEquals(3, sent.topK());
        assertEquals(8, sent.candidateK());
    }

    @Test
    void defaultsAppliedWhenRetrievalParamsMissing() {
        givenAnswer(response("回答", false, List.of()));

        chatService.ask(request("什么是 RAG？", "conv-1", null, null));

        RagAnswerRequest sent = capturePythonRequest();
        assertEquals(5, sent.topK());
        assertEquals(20, sent.candidateK());
    }

    @Test
    void requestToPythonCarriesNoConversationId() throws Exception {
        givenAnswer(response("回答", false, List.of()));

        chatService.ask(request("什么是 RAG？", "conv-secret", null, null));

        String json = objectMapper.writeValueAsString(capturePythonRequest());
        assertFalse(json.toLowerCase().contains("conversation"),
                "发往 Python 的请求体不得包含会话标识: " + json);
    }

    @Test
    void successResponseFieldsArePassedThrough() {
        RagSource source = source("doc-1:00007");
        givenAnswer(response("RAG 是检索增强生成。", false, List.of(source)));

        ChatService.AnswerResult result = chatService.ask(request("什么是 RAG？", "conv-1", null, null));

        assertEquals("RAG 是检索增强生成。", result.answer());
        assertFalse(result.refused());
        assertEquals("qwen2.5:7b", result.model());
        assertEquals(1, result.sources().size());
        ChatService.ChatSource mapped = result.sources().get(0);
        assertEquals("doc-1:00007", mapped.chunkId());
        assertEquals("doc-1", mapped.documentId());
        assertEquals("a.pdf", mapped.sourceFile());
        assertEquals("pdf", mapped.sourceType());
        assertEquals(2, mapped.pageNumber());
        assertEquals(7, mapped.chunkIndex());
        assertEquals(100, mapped.startOffset());
        assertEquals(356, mapped.endOffset());
        assertEquals(0.253, mapped.score(), 1e-9);
        assertEquals("相关片段", mapped.snippet());
        assertEquals(Map.of("top_k", 5, "candidate_k", 20), result.retrieval());
        assertTrue(result.persisted());
        assertNull(result.warning());
        assertNull(result.saveError());
    }

    @Test
    void nullSourceFieldsStayNullInsteadOfZero() {
        RagSource partial = new RagSource("doc-1:00001", null, "a.txt", "txt", null, null, null, null, null, null);
        givenAnswer(response("回答", false, List.of(partial)));

        ChatService.ChatSource mapped =
                chatService.ask(request("什么是 RAG？", "conv-1", null, null)).sources().get(0);

        assertNull(mapped.documentId());
        assertNull(mapped.pageNumber());
        assertNull(mapped.chunkIndex());
        assertNull(mapped.startOffset());
        assertNull(mapped.endOffset());
        assertNull(mapped.score());
        assertNull(mapped.snippet());
    }

    @Test
    void refusedResponseIsSuccessfulBusinessAnswerAndIsPersisted() {
        givenAnswer(response("未检索到相关资料，无法根据当前知识库回答该问题。", true, List.of()));

        ChatService.AnswerResult result = chatService.ask(request("本地库没有的问题", "conv-1", null, null));

        assertTrue(result.refused());
        assertTrue(result.persisted());
        assertEquals("未检索到相关资料，无法根据当前知识库回答该问题。", result.answer());
        assertEquals(List.of(), result.sources());

        ChatMessageRecord[] pair = capturePair();
        assertEquals("user", pair[0].role());
        assertEquals("assistant", pair[1].role());
        assertEquals("未检索到相关资料，无法根据当前知识库回答该问题。", pair[1].content());
        assertEquals("[]", pair[1].sources());
    }

    @Test
    void pythonHttpErrorPropagatesAndNothingIsPersisted() {
        InternalAiHttpException failure = new InternalAiHttpException(502, "内部 AI 服务返回 HTTP 502",
                new RuntimeException("ollama down"));
        when(aiClient.answerQuestion(any())).thenThrow(failure);

        InternalAiHttpException thrown = assertThrows(InternalAiHttpException.class,
                () -> chatService.ask(request("什么是 RAG？", "conv-1", null, null)));

        assertEquals(502, thrown.getStatusCode());
        verify(messages, never()).insertPair(any(), any());
    }

    @Test
    void connectionErrorPropagatesAndNothingIsPersisted() {
        when(aiClient.answerQuestion(any()))
                .thenThrow(new InternalAiConnectionException("连接被拒绝", new RuntimeException("refused")));

        assertThrows(InternalAiConnectionException.class,
                () -> chatService.ask(request("什么是 RAG？", "conv-1", null, null)));

        verify(messages, never()).insertPair(any(), any());
    }

    @Test
    void readTimeoutPropagatesAndNothingIsPersisted() {
        when(aiClient.answerQuestion(any()))
                .thenThrow(new InternalAiReadTimeoutException("读取超时", new RuntimeException("timeout")));

        assertThrows(InternalAiReadTimeoutException.class,
                () -> chatService.ask(request("什么是 RAG？", "conv-1", null, null)));

        verify(messages, never()).insertPair(any(), any());
    }

    @Test
    void pythonFailureIsNotDisguisedAsRefusal() {
        when(aiClient.answerQuestion(any()))
                .thenThrow(new InternalAiHttpException(502, "内部 AI 服务返回 HTTP 502",
                        new RuntimeException("model failure")));

        // 上游故障必须以异常上抛，绝不能被包装成 refused=true 的正常回答
        assertThrows(InternalAiHttpException.class,
                () -> chatService.ask(request("什么是 RAG？", "conv-1", null, null)));
        verify(messages, never()).insertPair(any(), any());
    }

    // ---------- C. 成对持久化 ----------

    @Test
    void successfulAnswerPersistsUserAndAssistantPair() {
        givenAnswer(response("回答正文", false, List.of(source("doc-1:00001"))));

        chatService.ask(request("  什么是 RAG？  ", "conv-1", null, null));

        ChatMessageRecord[] pair = capturePair();
        assertEquals("conv-1", pair[0].conversationId());
        assertEquals("conv-1", pair[1].conversationId());
        assertEquals("user", pair[0].role());
        assertEquals("assistant", pair[1].role());
        // 用户消息保存的是 strip 后、实际发送给 Python 的同一份文本
        assertEquals("什么是 RAG？", pair[0].content());
        assertEquals("回答正文", pair[1].content());
        assertNull(pair[1].id(), "id 必须由数据库生成，业务层不得伪造");
        assertNotNull(pair[0].createdAt());
        assertNotNull(pair[1].createdAt());
    }

    @Test
    void userMessageCarriesNoSourcesAndAssistantCarriesSourcesJson() throws Exception {
        RagSource source = source("doc-1:00001");
        givenAnswer(response("回答正文", false, List.of(source)));

        chatService.ask(request("什么是 RAG？", "conv-1", null, null));

        ChatMessageRecord[] pair = capturePair();
        assertNull(pair[0].sources(), "user 消息不应写入来源");

        List<ChatService.ChatSource> stored =
                objectMapper.readValue(pair[1].sources(), objectMapper.getTypeFactory()
                        .constructCollectionType(List.class, ChatService.ChatSource.class));
        assertEquals(1, stored.size());
        assertEquals("doc-1:00001", stored.get(0).chunkId());
        assertEquals(2, stored.get(0).pageNumber());
    }

    @Test
    void retrievalStatisticsAreNotStoredAsSources() {
        givenAnswer(response("回答正文", false, List.of(source("doc-1:00001"))));

        chatService.ask(request("什么是 RAG？", "conv-1", null, null));

        String storedSources = capturePair()[1].sources();
        assertFalse(storedSources.contains("candidate_k"), "检索聚合统计不得混入 sources: " + storedSources);
        assertFalse(storedSources.contains("top_k"), "检索聚合统计不得混入 sources: " + storedSources);
    }

    @Test
    void persistenceFailureStillReturnsTheGeneratedAnswer() {
        givenAnswer(response("回答正文", false, List.of(source("doc-1:00001"))));
        doThrow(new DataIntegrityViolationException("not null")).when(messages).insertPair(any(), any());

        ChatService.AnswerResult result = chatService.ask(request("什么是 RAG？", "conv-1", null, null));

        assertEquals("回答正文", result.answer());
        assertFalse(result.persisted());
        assertEquals(WARNING, result.warning());
        assertEquals("PERSISTENCE_ERROR", result.saveError());
        // 回答内容与来源照常透传，不因保存失败而缩水
        assertEquals(1, result.sources().size());
        assertEquals("conv-1", result.conversationId());
    }

    @Test
    void persistenceFailureDoesNotClaimHistoryWasSaved() {
        givenAnswer(response("回答正文", false, List.of()));
        doThrow(new DataIntegrityViolationException("constraint")).when(messages).insertPair(any(), any());

        ChatService.AnswerResult result = chatService.ask(request("什么是 RAG？", "conv-1", null, null));

        assertNotNull(result.warning(), "未保存时必须给出明确提示");
        assertFalse(result.persisted(), "未保存时不得声称已保存");
        // AnswerResult 结构本身不含任何消息 ID 字段，避免伪造持久化状态
        verify(messages).insertPair(any(), any());
        verify(messages, never()).findByConversationId(any());
    }

    @Test
    void sourcesSerializationFailureIsReportedAsNotSaved() throws Exception {
        ObjectMapper failing = mock(ObjectMapper.class);
        when(failing.writeValueAsString(any())).thenThrow(new SerializationFailure("boom"));
        ChatService service = new ChatService(validator, aiClient, messages, failing);
        givenAnswer(response("回答正文", false, List.of(source("doc-1:00001"))));

        ChatService.AnswerResult result = service.ask(request("什么是 RAG？", "conv-1", null, null));

        assertEquals("回答正文", result.answer());
        assertFalse(result.persisted());
        assertEquals(WARNING, result.warning());
        assertEquals("SOURCES_SERIALIZATION_FAILED", result.saveError());
        verify(messages, never()).insertPair(any(), any());
    }

    // ---------- D. 历史查询 ----------

    @Test
    void historyNormalizesConversationIdBeforeQuery() {
        when(messages.findByConversationId("conv-1")).thenReturn(List.of());

        assertEquals(List.of(), chatService.history("  conv-1  "));

        verify(messages).findByConversationId("conv-1");
    }

    @Test
    void historyRejectsBlankConversationIdWithoutQuerying() {
        ChatValidationException ex = assertThrows(ChatValidationException.class,
                () -> chatService.history("   "));

        assertEquals("conversationId 不能为空", ex.getMessage());
        verify(messages, never()).findByConversationId(any());
    }

    @Test
    void historyReturnsEmptyListForUnknownConversation() {
        when(messages.findByConversationId("conv-unknown")).thenReturn(List.of());

        assertEquals(List.of(), chatService.history("conv-unknown"));
    }

    @Test
    void historyParsesSourcesJsonAndKeepsRecordFields() throws Exception {
        // 生产写入的就是 ChatSource（camelCase）：这里按同一结构造数据，避免用 Python 侧
        // snake_case 的 RagSource 造出"实际不会出现的"历史 JSON
        String sourcesJson = objectMapper.writeValueAsString(List.of(
                new ChatService.ChatSource("doc-1:00001", "doc-1", "a.pdf", "pdf",
                        2, 7, 100, 356, 0.253, "相关片段")));
        when(messages.findByConversationId("conv-1")).thenReturn(List.of(
                new ChatMessageRecord(1L, "conv-1", "user", "什么是 RAG？", null, "2026-12-09T10:00:00Z"),
                new ChatMessageRecord(2L, "conv-1", "assistant", "回答正文", sourcesJson, "2026-12-09T10:00:01Z")));

        List<ChatService.MessageView> history = chatService.history("conv-1");

        assertEquals(2, history.size());
        assertEquals(1L, history.get(0).id());
        assertEquals("user", history.get(0).role());
        assertEquals(List.of(), history.get(0).sources(), "user 消息的 null sources 应降级为空列表");
        assertEquals(2L, history.get(1).id());
        assertEquals("assistant", history.get(1).role());
        assertEquals("2026-12-09T10:00:01Z", history.get(1).createdAt());
        assertEquals(1, history.get(1).sources().size());
        assertEquals("doc-1:00001", history.get(1).sources().get(0).chunkId());
        assertEquals(356, history.get(1).sources().get(0).endOffset());
    }

    @Test
    void persistedSourcesJsonRoundTripsThroughHistory() {
        givenAnswer(response("回答正文", false, List.of(source("doc-1:00001"))));

        ChatService.AnswerResult result = chatService.ask(request("什么是 RAG？", "conv-1", null, null));
        // 取出真正写入 sources 列的 JSON，再原样喂回历史查询
        String storedJson = capturePair()[1].sources();
        when(messages.findByConversationId("conv-1")).thenReturn(List.of(
                new ChatMessageRecord(2L, "conv-1", "assistant", result.answer(), storedJson,
                        "2026-12-09T10:00:01Z")));

        List<ChatService.MessageView> history = chatService.history("conv-1");

        assertEquals(1, history.get(0).sources().size(), "落库的 sources 必须能被历史查询原样读回");
        assertEquals(result.sources().get(0), history.get(0).sources().get(0),
                "实时响应与历史回读的来源记录必须完全一致");
        assertEquals(0.253, history.get(0).sources().get(0).score(), 1e-9);
    }

    @Test
    void corruptSourcesJsonDegradesToEmptyListWithoutFailingHistory() {
        when(messages.findByConversationId("conv-1")).thenReturn(List.of(
                new ChatMessageRecord(1L, "conv-1", "user", "问题", null, "2026-12-09T10:00:00Z"),
                new ChatMessageRecord(2L, "conv-1", "assistant", "回答一", "{not-json", "2026-12-09T10:00:01Z"),
                new ChatMessageRecord(3L, "conv-1", "user", "追问", null, "2026-12-09T10:00:02Z"),
                new ChatMessageRecord(4L, "conv-1", "assistant", "回答二", "[{\"chunkId\":\"c1\"}]",
                        "2026-12-09T10:00:03Z")));

        List<ChatService.MessageView> history = chatService.history("conv-1");

        assertEquals(4, history.size(), "单条 sources 损坏不得导致整次历史查询失败");
        assertEquals(List.of(), history.get(1).sources(), "损坏的 sources 必须降级为空列表");
        assertEquals("c1", history.get(3).sources().get(0).chunkId(), "其他消息的来源必须正常解析");
    }

    @Test
    void historyPreservesRepositoryOrder() {
        when(messages.findByConversationId("conv-1")).thenReturn(List.of(
                new ChatMessageRecord(10L, "conv-1", "user", "第一问", null, "2026-12-09T10:00:00Z"),
                new ChatMessageRecord(11L, "conv-1", "assistant", "第一答", "[]", "2026-12-09T10:00:01Z")));

        List<ChatService.MessageView> history = chatService.history("conv-1");

        assertEquals(10L, history.get(0).id());
        assertEquals(11L, history.get(1).id());
    }

    /** 用于模拟来源 JSON 序列化失败（{@link JsonProcessingException} 的受保护构造器不能直接 new）。 */
    private static final class SerializationFailure extends JsonProcessingException {
        SerializationFailure(String message) {
            super(message);
        }
    }
}
