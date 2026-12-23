package com.localrag.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.localrag.client.InternalAiClient;
import com.localrag.client.RagAnswerRequest;
import com.localrag.client.RagAnswerResponse;
import com.localrag.client.RagSource;
import com.localrag.model.ChatMessageRecord;
import com.localrag.repository.ChatMessageRepository;
import com.localrag.service.exception.ChatValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 问答业务层（PHASE 4.1-A / S4）：把参数校验、Python 内部 AI 调用与消息持久化
 * 串成一条完整业务链。
 *
 * <p>调用链：</p>
 * <pre>
 * ChatRequest
 *   → ChatRequestValidator.validate(...)          参数校验（S3，唯一一套规则）
 *   → conversationId 规范化 / 缺失时生成 32 位 UUID
 *   → InternalAiClient.answerQuestion(...)        调用 Python（不传 conversationId）
 *   → 成功结果 → ChatMessageRepository.insertPair  同一事务成对写入 user/assistant
 *   → AnswerResult（含 persisted / warning / saveError）
 * </pre>
 *
 * <p>降级语义（S1 TU1，已由用户确认结构）：Python 成功但消息历史保存失败时，
 * 回答照常返回 200，响应里以 {@code persisted=false} + {@code warning} 如实表达
 * "未保存"，<b>不</b>伪造消息 ID、<b>不</b>把回答改成失败响应、<b>不</b>声称历史已保存。</p>
 *
 * <p>边界：本层不实现 HTTP 接口（Controller 属 S5）、不修改 Python 源码、
 * 不重新执行检索、不改写 Python 返回的来源字段。</p>
 */
@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    /** chat_messages.role 的取值（与既有表结构一致）。 */
    static final String ROLE_USER = "user";
    static final String ROLE_ASSISTANT = "assistant";

    /** 回答已生成但历史未保存时的对外提示（不得声称已保存）。 */
    static final String HISTORY_NOT_SAVED_WARNING = "回答已生成，但消息历史保存失败";

    /** 来源 JSON 序列化失败：未写库，也就没有任何消息被保存。 */
    static final String SAVE_ERROR_SOURCES_SERIALIZATION = "SOURCES_SERIALIZATION_FAILED";
    /** 数据库写入失败（事务已回滚，不会留下半成品记录）。 */
    static final String SAVE_ERROR_PERSISTENCE = "PERSISTENCE_ERROR";

    private static final TypeReference<List<ChatSource>> SOURCES_TYPE = new TypeReference<>() {
    };

    private final ChatRequestValidator validator;
    private final InternalAiClient aiClient;
    private final ChatMessageRepository messages;
    private final ObjectMapper objectMapper;

    public ChatService(ChatRequestValidator validator,
                       InternalAiClient aiClient,
                       ChatMessageRepository messages,
                       ObjectMapper objectMapper) {
        this.validator = validator;
        this.aiClient = aiClient;
        this.messages = messages;
        this.objectMapper = objectMapper;
    }

    // ---------- 问答 ----------

    /**
     * 执行一次问答：校验 → 调用 Python → 成对持久化 → 返回业务结果。
     *
     * <p>失败语义：</p>
     * <ul>
     *   <li>参数不合法 → {@link ChatValidationException}（不调用 Python、不写消息）；</li>
     *   <li>Python 调用失败 → 原样抛出 S2 已冻结的 {@code InternalAi*Exception}
     *       （不写消息、不伪装成拒答）；</li>
     *   <li>Python 成功但持久化失败 → 正常返回 {@link AnswerResult}，
     *       其中 {@code persisted=false} 且 {@code warning}/{@code saveError} 非空。</li>
     * </ul>
     *
     * @param request 问答请求（{@code conversationId} 为 null 表示新建会话）
     * @return 业务结果（含回答、来源、模型、检索统计与持久化状态）
     */
    public AnswerResult ask(ChatRequest request) {
        if (request == null) {
            throw new ChatValidationException("问题不能为空");
        }

        // 1) 参数校验：question → conversationId → topK → candidateK，首个错误即抛出
        ChatRequestValidator.Params params = validator.validate(
                request.question(), request.conversationId(), request.topK(), request.candidateK());

        // 2) conversationId：必须使用校验器返回的规范化值；未提供时在业务层生成
        String conversationId = params.conversationId() != null
                ? params.conversationId()
                : newConversationId();

        // 3) question：校验用的是 strip 后文本，发送给 Python 与落库同样使用 strip 后文本
        //    （S4 决策，理由见实施报告：避免"校验 1~1000 字符、实际传输/存储更多字符"的口径分裂）
        String question = request.question().strip();

        // 4) 调用 Python（会话标识不进内部服务；失败异常原样上抛，不写历史）
        RagAnswerResponse answer = aiClient.answerQuestion(
                new RagAnswerRequest(question, params.topK(), params.candidateK()));

        // 5) 结果处理 + 成对持久化（refused 属正常业务响应，同样落库）
        return persist(conversationId, question, answer);
    }

    /**
     * 成功生成回答后的持久化与降级。
     *
     * <p>任何一步失败都不会改变已经生成的回答：返回 {@code persisted=false} 的结果，
     * 仅记录一条不含用户内容的服务端诊断日志。</p>
     */
    private AnswerResult persist(String conversationId, String question, RagAnswerResponse answer) {
        List<ChatSource> sources = toChatSources(answer.sources());

        String sourcesJson;
        try {
            sourcesJson = objectMapper.writeValueAsString(sources);
        } catch (JsonProcessingException e) {
            log.warn("问答成功但来源 JSON 序列化失败，消息历史未保存: conversationId={}, cause={}",
                    conversationId, e.getClass().getSimpleName());
            return notSaved(conversationId, answer, sources, SAVE_ERROR_SOURCES_SERIALIZATION);
        }

        String now = Instant.now().toString();
        try {
            messages.insertPair(
                    new ChatMessageRecord(null, conversationId, ROLE_USER, question, null, now),
                    new ChatMessageRecord(null, conversationId, ROLE_ASSISTANT, answer.answer(), sourcesJson, now));
        } catch (RuntimeException e) {
            // 不记录异常 message（可能含用户问题内容），只记录类型与业务标识
            log.warn("问答成功但消息历史保存失败（整对已回滚）: conversationId={}, cause={}",
                    conversationId, e.getClass().getSimpleName());
            return notSaved(conversationId, answer, sources, SAVE_ERROR_PERSISTENCE);
        }

        return new AnswerResult(
                conversationId,
                answer.answer(),
                Boolean.TRUE.equals(answer.refused()),
                answer.model(),
                sources,
                answer.retrieval(),
                true,
                null,
                null);
    }

    private static AnswerResult notSaved(String conversationId,
                                         RagAnswerResponse answer,
                                         List<ChatSource> sources,
                                         String saveError) {
        return new AnswerResult(
                conversationId,
                answer.answer(),
                Boolean.TRUE.equals(answer.refused()),
                answer.model(),
                sources,
                answer.retrieval(),
                false,
                HISTORY_NOT_SAVED_WARNING,
                saveError);
    }

    private static String newConversationId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    // ---------- 历史消息 ----------

    /**
     * 查询某个会话的历史消息（按 id 升序，契约见 S1 + 用户确认）。
     *
     * <p>降级规则：单条消息的 {@code sources} JSON 损坏时只把该条的来源降级为空列表
     * （{@code []}）并记录告警，不让整次历史查询失败；未知会话返回空列表。</p>
     *
     * @param conversationId 会话标识（必填，会先规范化）
     * @return 历史消息列表（无记录时为空列表，不为 null）
     * @throws ChatValidationException conversationId 缺失/空白/不合法
     */
    public List<MessageView> history(String conversationId) {
        String normalized = validator.normalizeConversationId(conversationId, true);
        List<ChatMessageRecord> records = messages.findByConversationId(normalized);
        if (records == null || records.isEmpty()) {
            return List.of();
        }
        List<MessageView> views = new ArrayList<>(records.size());
        for (ChatMessageRecord record : records) {
            views.add(new MessageView(
                    record.id(),
                    record.role(),
                    record.content(),
                    parseSources(record.conversationId(), record.id(), record.sources()),
                    record.createdAt()));
        }
        return List.copyOf(views);
    }

    private List<ChatSource> parseSources(String conversationId, Long messageId, String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<ChatSource> parsed = objectMapper.readValue(json, SOURCES_TYPE);
            return parsed == null ? List.of() : List.copyOf(parsed);
        } catch (JsonProcessingException e) {
            log.warn("历史消息 sources JSON 损坏，已降级为空列表: conversationId={}, messageId={}",
                    conversationId, messageId);
            return List.of();
        }
    }

    private static List<ChatSource> toChatSources(List<RagSource> sources) {
        if (sources == null || sources.isEmpty()) {
            return List.of();
        }
        List<ChatSource> converted = new ArrayList<>(sources.size());
        for (RagSource source : sources) {
            if (source == null) {
                continue;
            }
            converted.add(new ChatSource(
                    source.chunkId(),
                    source.documentId(),
                    source.sourceFile(),
                    source.sourceType(),
                    source.pageNumber(),
                    source.chunkIndex(),
                    source.startOffset(),
                    source.endOffset(),
                    source.score(),
                    source.snippet()));
        }
        return List.copyOf(converted);
    }

    // ---------- 返回结构 ----------

    /**
     * 一次问答请求（S5 的 Controller 直接反序列化为本类型）。
     *
     * @param question       问题文本（必填）
     * @param conversationId 会话标识；{@code null} 表示由服务端生成新的 32 位 UUID
     * @param topK           返回检索条数（可空，缺省 5）
     * @param candidateK     单路候选条数（可空，缺省 20，需 ≥ topK）
     */
    public record ChatRequest(
            String question,
            String conversationId,
            Integer topK,
            Integer candidateK
    ) {
    }

    /**
     * 对外来源记录（camelCase，与前端契约一致；来源字段一律可空，缺失保持 null 而不是 0）。
     *
     * <p>本类型同时也是 {@code chat_messages.sources} 的持久化结构——
     * 历史回读与实时响应因此完全同构。</p>
     */
    public record ChatSource(
            String chunkId,
            String documentId,
            String sourceFile,
            String sourceType,
            Integer pageNumber,
            Integer chunkIndex,
            Integer startOffset,
            Integer endOffset,
            Double score,
            String snippet
    ) {
    }

    /**
     * 问答业务结果（S1 冻结 + 用户确认的 warning 结构）。
     *
     * @param conversationId 本次问答使用的规范化会话标识（新建时为新生成的 UUID）
     * @param answer         回答正文（拒答时为固定拒答文案）
     * @param refused        是否因"检索无据"而拒答（上游故障不会置为 true）
     * @param model          实际使用的模型名
     * @param sources        来源列表（无来源为空列表，不为 null）
     * @param retrieval      检索聚合统计（仅诊断用途，可能为 null）
     * @param persisted      消息历史是否成功保存
     * @param warning        未保存时的提示文案；已保存为 null
     * @param saveError      未保存时的原因码（{@code SOURCES_SERIALIZATION_FAILED} /
     *                       {@code PERSISTENCE_ERROR}）；已保存为 null
     */
    public record AnswerResult(
            String conversationId,
            String answer,
            boolean refused,
            String model,
            List<ChatSource> sources,
            Map<String, Object> retrieval,
            boolean persisted,
            String warning,
            String saveError
    ) {
    }

    /**
     * 单条历史消息。
     *
     * @param id        数据库自增 ID
     * @param role      {@code user} / {@code assistant}
     * @param content   消息正文
     * @param sources   来源列表（user 消息与 JSON 损坏的条目为空列表）
     * @param createdAt 记录创建时间（ISO-8601 文本）
     */
    public record MessageView(
            Long id,
            String role,
            String content,
            List<ChatSource> sources,
            String createdAt
    ) {
    }
}
