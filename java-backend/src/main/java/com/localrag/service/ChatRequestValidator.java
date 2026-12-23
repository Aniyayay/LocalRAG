package com.localrag.service;

import com.localrag.service.exception.ChatValidationException;
import org.springframework.stereotype.Component;

/**
 * 问答请求参数校验与规范化（S3，纯内存逻辑）。
 *
 * <p>职责边界：</p>
 * <ul>
 *   <li>只做参数校验与规范化，<b>不访问数据库</b>、<b>不调用 Python Client</b>、<b>不依赖 Controller</b>；
 *   </li>
 *   <li>不生成会话标识（UUID 由业务层在 S4 生成）、不组装回答、不写消息；</li>
 *   <li>校验失败统一抛 {@link ChatValidationException}（→ HTTP 400 {@code VALIDATION_ERROR}）。</li>
 * </ul>
 *
 * <p>冻结规则来源：PHASE 4.1-A S1 契约（FINAL）。</p>
 * <ul>
 *   <li>{@code question}：非 null；{@code strip()} 后长度 1～1000；不补默认值、不静默截断；</li>
 *   <li>{@code conversationId}：{@code raw → strip() → 校验 → 使用 normalized}；
 *       长度为 1～64；字符集 {@code [A-Za-z0-9_-]}；POST（可选）与 GET（必填）共用同一函数；</li>
 *   <li>{@code topK}：缺省 5；1～20；不把非法值修正为边界值；</li>
 *   <li>{@code candidateK}：缺省 20；1～100；必须 {@code >= topK}；</li>
 *   <li>校验顺序：{@code question → conversationId → topK → candidateK}，首个错误即抛出。</li>
 * </ul>
 *
 * <p>注意：{@code question} 只做校验，<b>不返回</b>处理后的值——"发送给 Python 的问题文本
 * 是否使用 strip 后的值"由 S4 的业务层决定，S1 未冻结该点。</p>
 */
@Component
public class ChatRequestValidator {

    /** 问题长度上限（S1 冻结）。 */
    public static final int QUESTION_MAX_LENGTH = 1000;
    /** topK 默认值（S1 冻结）。 */
    public static final int DEFAULT_TOP_K = 5;
    /** topK 下限 / 上限。 */
    public static final int TOP_K_MIN = 1;
    public static final int TOP_K_MAX = 20;
    /** candidateK 默认值（S1 冻结）。 */
    public static final int DEFAULT_CANDIDATE_K = 20;
    /** candidateK 下限 / 上限。 */
    public static final int CANDIDATE_K_MIN = 1;
    public static final int CANDIDATE_K_MAX = 100;
    /** conversationId 长度上限（下限为 1，非空即满足）。 */
    public static final int CONVERSATION_ID_MAX_LENGTH = 64;

    /**
     * 校验问题文本。
     *
     * <p>只校验不返回：调用方若需要 strip 后的文本，由业务层自行决定（S4）。</p>
     *
     * @param question 原始问题文本
     * @throws ChatValidationException 为 null 或 strip 后为空（"问题不能为空"）；
     *                                 或 strip 后长度超过 {@value #QUESTION_MAX_LENGTH}
     *                                 （"问题长度不能超过 1000 个字符"）
     */
    public void validateQuestion(String question) {
        if (question == null) {
            throw new ChatValidationException("问题不能为空");
        }
        String stripped = question.strip();
        if (stripped.isEmpty()) {
            throw new ChatValidationException("问题不能为空");
        }
        if (stripped.length() > QUESTION_MAX_LENGTH) {
            throw new ChatValidationException(
                    "问题长度不能超过 " + QUESTION_MAX_LENGTH + " 个字符");
        }
    }

    /**
     * 会话标识规范化 + 校验（POST 与 GET 共用此唯一实现）。
     *
     * <p>规范化链：{@code raw → strip() → 校验 → 返回 normalized}。调用方必须使用
     * <b>返回值</b>（而不是入参 raw）作为后续 Python 调用、持久化与响应中的会话标识，
     * 避免"校验一个值、存储另一个值"。</p>
     *
     * @param raw      原始会话标识（可为 null）
     * @param required {@code true} 表示必填（GET 路径参数）；{@code false} 表示可选（POST 请求体）
     * @return 规范化后的会话标识；{@code raw == null && !required} 时返回 {@code null}
     *         （由业务层生成 UUID）
     * @throws ChatValidationException 必填却为 null / strip 后为空 / 长度超过 64 /
     *                                 含 {@code [A-Za-z0-9_-]} 之外的字符
     */
    public String normalizeConversationId(String raw, boolean required) {
        if (raw == null) {
            if (required) {
                throw new ChatValidationException("conversationId 不能为空");
            }
            return null;
        }
        String normalized = raw.strip();
        if (normalized.isEmpty()) {
            // 显式传入空白不等于"未提供"：POST 场景同样拒绝，避免调用方误以为会生成新会话
            throw new ChatValidationException("conversationId 不能为空");
        }
        if (normalized.length() > CONVERSATION_ID_MAX_LENGTH) {
            throw new ChatValidationException("conversationId 不合法");
        }
        for (int index = 0; index < normalized.length(); index++) {
            char ch = normalized.charAt(index);
            boolean allowed = (ch >= 'A' && ch <= 'Z')
                    || (ch >= 'a' && ch <= 'z')
                    || (ch >= '0' && ch <= '9')
                    || ch == '_' || ch == '-';
            if (!allowed) {
                throw new ChatValidationException("conversationId 不合法");
            }
        }
        return normalized;
    }

    /**
     * 规范化 topK：缺省使用 {@value #DEFAULT_TOP_K}，否则校验范围 1～20。
     *
     * @param topK 原始值（可为 null）
     * @return 生效值（非 null）
     * @throws ChatValidationException 越界（不做边界值自动修正）
     */
    public int resolveTopK(Integer topK) {
        if (topK == null) {
            return DEFAULT_TOP_K;
        }
        if (topK < TOP_K_MIN || topK > TOP_K_MAX) {
            throw new ChatValidationException(
                    "topK 必须在 " + TOP_K_MIN + "~" + TOP_K_MAX + " 之间");
        }
        return topK;
    }

    /**
     * 规范化 candidateK：缺省使用 {@value #DEFAULT_CANDIDATE_K}，否则校验 1～100 且 {@code >= topK}。
     *
     * @param candidateK 原始值（可为 null）
     * @param topK       已经过 {@link #resolveTopK(Integer)} 的生效 topK
     * @return 生效值（非 null）
     * @throws ChatValidationException 越界或小于 topK
     */
    public int resolveCandidateK(Integer candidateK, int topK) {
        int effective = candidateK == null ? DEFAULT_CANDIDATE_K : candidateK;
        if (effective < CANDIDATE_K_MIN || effective > CANDIDATE_K_MAX) {
            throw new ChatValidationException(
                    "candidateK 必须在 " + CANDIDATE_K_MIN + "~" + CANDIDATE_K_MAX + " 之间");
        }
        if (effective < topK) {
            throw new ChatValidationException("candidateK 必须大于或等于 topK");
        }
        return effective;
    }

    /**
     * 按冻结顺序一次性校验问答参数：{@code question → conversationId → topK → candidateK}。
     *
     * <p>返回的 {@link Params} 只包含已规范化/已定值的会话标识与检索参数；
     * {@code question} 不放入返回值（是否 strip 由业务层决定）。</p>
     *
     * @param question       问题文本
     * @param conversationId 会话标识（{@code null} 表示未提供）
     * @param topK           topK 原始值
     * @param candidateK     candidateK 原始值
     * @return 校验通过的参数
     * @throws ChatValidationException 首个校验错误
     */
    public Params validate(String question, String conversationId, Integer topK, Integer candidateK) {
        validateQuestion(question);
        String normalizedConversationId = normalizeConversationId(conversationId, false);
        int effectiveTopK = resolveTopK(topK);
        int effectiveCandidateK = resolveCandidateK(candidateK, effectiveTopK);
        return new Params(normalizedConversationId, effectiveTopK, effectiveCandidateK);
    }

    /**
     * 校验通过后的问答参数（会话标识为规范化值；{@code null} 表示需要业务层生成）。
     *
     * @param conversationId 规范化后的会话标识，或 {@code null}
     * @param topK           生效的 topK
     * @param candidateK     生效的 candidateK
     */
    public record Params(String conversationId, int topK, int candidateK) {
    }
}
