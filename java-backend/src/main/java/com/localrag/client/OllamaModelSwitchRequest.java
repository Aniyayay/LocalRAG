package com.localrag.client;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Java → Python {@code PUT /internal/ollama/model} 的请求体。
 *
 * <p>只承载模型名一个字段：地址变更需要重启，不在本接口范围内。</p>
 *
 * @param model 目标模型名
 */
public record OllamaModelSwitchRequest(
        @JsonProperty("model") String model
) {
}