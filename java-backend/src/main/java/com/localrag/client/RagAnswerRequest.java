package com.localrag.client;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Python {@code POST /internal/rag/answer} 的请求体。
 *
 * <p>字段与 Python 侧内部契约一一对应（snake_case）：{@code question}、{@code top_k}、
 * {@code candidate_k}。Java 侧使用 camelCase 字段名，通过 {@link JsonProperty} 映射。</p>
 *
 * <p>注意：</p>
 * <ul>
 *   <li>本 DTO <b>不包含</b> {@code conversationId}——会话标识只属于 Java 对外接口，内部服务无需感知；</li>
 *   <li>本 DTO <b>不做</b>参数校验（{@code top_k}/{@code candidate_k} 的取值约束由调用方
 *       {@code ChatService} 在 S3/S4 校验；本层只负责传输）；</li>
 *   <li>不添加契约之外的可选字段，避免与 Python 侧产生歧义。</li>
 * </ul>
 *
 * @param question   用户问题（非空，由调用方保证）
 * @param topK       返回的检索结果条数（对应 {@code top_k}）
 * @param candidateK 单路候选条数（对应 {@code candidate_k}，需 ≥ {@code top_k}）
 */
public record RagAnswerRequest(
        @JsonProperty("question") String question,
        @JsonProperty("top_k") Integer topK,
        @JsonProperty("candidate_k") Integer candidateK
) {
}
