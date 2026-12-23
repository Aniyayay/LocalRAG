package com.localrag.service;

import java.util.List;

/**
 * Ollama 生效配置快照（PHASE 6-D-2）。
 *
 * <p>由 {@link OllamaConfigStore#resolve()} 计算得出：包含"生效值 + 每个字段的来源 + 错误/提示"，
 * 供 {@link OllamaStatusService} 原样曝光，便于前端与排障人员明确知道
 * "这个值是从哪一层来的、有没有被判定为非法"。</p>
 *
 * <p>重要语义：{@code valid=false} 表示用户配置存在非法项，此时<b>不会</b>静默切换到另一种行为，
 * 而是在状态接口中明确报告 {@code errors}。</p>
 *
 * @param baseUrl      生效的 Ollama 地址
 * @param model        生效的模型名（"配置模型"，不是 Python 运行时模型）
 * @param proxyMode    生效代理模式：{@code system} / {@code direct}
 * @param baseUrlSource 地址来源：{@code spring} / {@code env} / {@code file} / {@code default}
 * @param modelSource   模型来源（同上）
 * @param proxySource   代理来源（同上）
 * @param errors       非法项说明（空列表表示合法）
 * @param warnings     非阻断提示（例如环境变量名风险、文件损坏回退）
 * @param configPath   配置文件路径（绝对路径，供排障）
 * @param fileExists   配置文件当前是否存在
 */
public record OllamaSettings(
        String baseUrl,
        String model,
        String proxyMode,
        String baseUrlSource,
        String modelSource,
        String proxySource,
        List<String> errors,
        List<String> warnings,
        String configPath,
        boolean fileExists
) {

    public OllamaSettings {
        errors = errors == null ? List.of() : List.copyOf(errors);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }

    /** 配置是否完全合法（无错误项）。 */
    public boolean valid() {
        return errors.isEmpty();
    }

    /** 是否使用系统代理。 */
    public boolean useSystemProxy() {
        return OllamaConfigStore.PROXY_MODE_SYSTEM.equals(proxyMode);
    }
}
