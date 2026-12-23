package com.localrag.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Python {@code GET /internal/ollama/precheck} 的响应 DTO（PHASE 6-D-1 已实现契约）。
 *
 * <p>{@code qaReady=true} 仅表示"启动预检查通过"（可连接 + 模型列表可读 + 模型存在 +
 * {@code /api/show} 成功），<b>不</b>代表实际推理必然成功。</p>
 *
 * @param qaReady       四项预检查是否全部通过
 * @param checks        逐项检查明细
 * @param reason        失败原因（通过时为 null）
 * @param model         被检查的模型（Python 运行时模型）
 * @param showSupported {@code /api/show} 是否可用（404 时判定为不支持）
 * @param note          语义边界说明
 * @param checkedAt     采集时间
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record InternalOllamaPrecheck(
        @JsonProperty("qaReady") Boolean qaReady,
        @JsonProperty("checks") List<PrecheckItem> checks,
        @JsonProperty("reason") String reason,
        @JsonProperty("model") String model,
        @JsonProperty("showSupported") Boolean showSupported,
        @JsonProperty("note") String note,
        @JsonProperty("checkedAt") String checkedAt
) {

    /** 单项预检查结果（额外字段如 version/modelCount/supported 由 Python 提供，本项目只取通用三项）。 */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PrecheckItem(
            @JsonProperty("name") String name,
            @JsonProperty("ok") Boolean ok,
            @JsonProperty("detail") String detail
    ) {
    }
}