package com.localrag.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Python {@code GET /internal/ollama/status} 的响应 DTO（PHASE 6-D-1 已实现契约）。
 *
 * <p>字段与 Python 侧一一对应；{@code models} 为 {@code null} 表示"模型列表读取失败"，
 * 空列表表示"读取成功但没有任何模型"——两者语义不同，<b>不得</b>混为一谈。</p>
 *
 * @param config                 Python 侧生效配置视图（与 Java 侧配置可能不同源，仅用于对照展示）
 * @param state                  {@code UNKNOWN} / {@code UNREACHABLE} / {@code REACHABLE}
 * @param reachable              是否可连接
 * @param version                版本号（不可达时为 null）
 * @param proxyMode              Python 侧代理模式
 * @param selectedModel          Python 运行时当前使用的模型
 * @param selectedModelInstalled 运行时模型是否在已安装列表中（列表不可读时为 null）
 * @param models                 已安装模型列表（失败为 null）
 * @param modelCount             模型数量（失败为 null）
 * @param reason                 失败原因
 * @param errorKind              失败类别（unreachable / timeout / http_error / invalid_response …）
 * @param checkedAt              采集时间
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record InternalOllamaStatus(
        @JsonProperty("config") OllamaConfigView config,
        @JsonProperty("state") String state,
        @JsonProperty("reachable") Boolean reachable,
        @JsonProperty("version") String version,
        @JsonProperty("proxyMode") String proxyMode,
        @JsonProperty("selectedModel") String selectedModel,
        @JsonProperty("selectedModelInstalled") Boolean selectedModelInstalled,
        @JsonProperty("models") List<OllamaModelInfo> models,
        @JsonProperty("modelCount") Integer modelCount,
        @JsonProperty("reason") String reason,
        @JsonProperty("errorKind") String errorKind,
        @JsonProperty("checkedAt") String checkedAt
) {

    /** Python 侧配置视图。 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OllamaConfigView(
            @JsonProperty("baseUrl") String baseUrl,
            @JsonProperty("model") String model,
            @JsonProperty("useProxy") Boolean useProxy,
            @JsonProperty("proxyMode") String proxyMode,
            @JsonProperty("proxySource") String proxySource,
            @JsonProperty("valid") Boolean valid,
            @JsonProperty("errors") List<String> errors,
            @JsonProperty("warnings") List<String> warnings
    ) {
    }

    /** 单个已安装模型。 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OllamaModelInfo(
            @JsonProperty("name") String name,
            @JsonProperty("size") Long size,
            @JsonProperty("modifiedAt") String modifiedAt
    ) {
    }
}