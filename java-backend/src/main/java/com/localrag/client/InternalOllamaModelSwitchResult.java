package com.localrag.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Python {@code PUT /internal/ollama/model} 的成功响应 DTO。
 *
 * <p>{@code persisted} 恒为 {@code false}：Python 只切换进程内模型，持久化由 Java 负责。</p>
 *
 * @param model         切换后的运行时模型
 * @param previousModel 切换前的运行时模型
 * @param appliedAt     切换生效时间
 * @param persisted     Python 侧是否持久化（本阶段恒为 false）
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record InternalOllamaModelSwitchResult(
        @JsonProperty("model") String model,
        @JsonProperty("previousModel") String previousModel,
        @JsonProperty("appliedAt") String appliedAt,
        @JsonProperty("persisted") Boolean persisted
) {
}