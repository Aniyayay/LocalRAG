package com.localrag.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;

/**
 * Python {@code POST /internal/rag/answer} 的成功响应体。
 *
 * <p>字段与 Python 侧契约一一对应：{@code answer / refused / model / sources / retrieval}。</p>
 *
 * <p>约定与约束（PHASE 4.1-A S1 冻结契约）：</p>
 * <ul>
 *   <li>{@code answer / refused / model / sources} 为必需字段；{@link InternalAiClient}
 *       会在反序列化后校验其非 null（缺失即抛
 *       {@link com.localrag.client.exception.InternalAiInvalidResponseException}），
 *       避免把结构不完整的响应当成成功；</li>
 *   <li>{@code retrieval} 只包含聚合统计（如 {@code top_k / candidate_k / hits}），
 *       <b>不包含完整 Chunk 列表</b>；此处用 {@code Map<String, Object>} 承载，
 *       对 Python 侧未来新增的聚合字段保持兼容，不在本节重新定义内部结构；</li>
 *   <li>{@code sources} 中每条记录的字段可空性见 {@link RagSource}；</li>
 *   <li>类级 {@link JsonIgnoreProperties} 允许响应中出现未知字段（前向兼容）。</li>
 * </ul>
 *
 * @param answer    回答正文；拒答时为固定拒答文案
 * @param refused   是否因"检索无据"而拒答（模型故障不得用该字段表达）
 * @param model     实际使用的 Ollama 模型名
 * @param sources   来源记录列表（可为空列表，不得为 null）
 * @param retrieval 检索聚合统计（可为 null，仅用于诊断）
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RagAnswerResponse(
        @JsonProperty("answer") String answer,
        @JsonProperty("refused") Boolean refused,
        @JsonProperty("model") String model,
        @JsonProperty("sources") List<RagSource> sources,
        @JsonProperty("retrieval") Map<String, Object> retrieval
) {
}
