package com.localrag.service;

import java.util.List;

/**
 * {@code GET /api/ollama/status} 的响应快照（PHASE 6-D-2）。
 *
 * <p>设计要点：把"配置事实""连接事实""模型事实""问答就绪""一致性"分成五个区块，
 * 避免前端从一句 {@code qaReady=false} 里猜原因；每个区块都带自己的
 * {@code reason}/{@code errorKind}，可直接展示。</p>
 *
 * <p><b>Q&amp;A READY 的判定口径</b>（必须同时满足）：配置合法、Python 内部服务可用、
 * Ollama 可连接、模型列表读取成功、配置模型存在于列表中、{@code /api/show} 预检查通过、
 * 运行时模型与配置模型一致、无未恢复的一致性异常。任一条件不满足即为 {@code false}，
 * 并在 {@code qa.reason()} 中给出**第一条**不满足的原因。</p>
 *
 * <p>该快照与 Application READY **无关**：Ollama 不可用不会影响
 * {@code /api/index/status} 的 {@code ready}，也不会影响文档管理。</p>
 *
 * @param config      生效配置视图（含来源、错误、提示、配置文件路径）
 * @param connection  连接事实（Python 可用性 + Ollama 可达性/版本）
 * @param models      模型事实（列表是否可读、数量、名称、配置模型是否存在）
 * @param qa          问答就绪（五项检查 + 一致性 + 预检查明细）
 * @param consistency 运行时模型与配置模型的对照，以及启动同步状态
 * @param checkedAt   本次采集时间（ISO-8601）
 */
public record OllamaStatusSnapshot(
        ConfigView config,
        ConnectionView connection,
        ModelsView models,
        QaView qa,
        ConsistencyView consistency,
        String checkedAt
) {

    /**
     * 生效配置视图。
     *
     * @param baseUrl      生效地址
     * @param model        生效模型（配置模型）
     * @param proxyMode    {@code system} / {@code direct}
     * @param proxySource  代理配置来源：spring / env / file / default
     * @param baseUrlSource 地址来源
     * @param modelSource   模型来源
     * @param configPath   配置文件绝对路径
     * @param fileExists   配置文件是否存在
     * @param valid        配置是否合法
     * @param errors       非法项
     * @param warnings     非阻断提示
     */
    public record ConfigView(
            String baseUrl,
            String model,
            String proxyMode,
            String proxySource,
            String baseUrlSource,
            String modelSource,
            String configPath,
            boolean fileExists,
            boolean valid,
            List<String> errors,
            List<String> warnings
    ) {
    }

    /**
     * 连接视图。
     *
     * @param pythonAvailable 内部 AI 服务（Python）是否可用
     * @param reachable       Ollama 是否可连接
     * @param state           {@code UNKNOWN} / {@code UNREACHABLE} / {@code REACHABLE}
     * @param version         Ollama 版本（不可达时为 null）
     * @param reason          不可用原因
     * @param errorKind       原因分类
     */
    public record ConnectionView(
            boolean pythonAvailable,
            boolean reachable,
            String state,
            String version,
            String reason,
            String errorKind
    ) {
    }

    /**
     * 模型视图。
     *
     * @param listAvailable        模型列表是否读取成功（{@code false} 表示读取失败）
     * @param count                模型数量（读取失败为 null）
     * @param installed            已安装模型名（读取失败为 null，空列表表示没有模型）
     * @param configuredModelExists 配置模型是否在列表中（列表不可读时为 null）
     */
    public record ModelsView(
            boolean listAvailable,
            Integer count,
            List<String> installed,
            Boolean configuredModelExists
    ) {
    }

    /**
     * 问答就绪视图。
     *
     * @param ready                Q&amp;A READY 最终结论
     * @param showOk               {@code /api/show} 预检查是否成功（未执行时为 null）
     * @param showSupported        该 Ollama 版本是否支持 {@code /api/show}
     * @param reason               不为 READY 时的第一条原因
     * @param runtimeModel         Python 运行时模型
     * @param runtimeMatchesConfig 运行时模型是否等于配置模型
     * @param checks               预检查逐项明细
     * @param note                 预检查语义边界说明
     */
    public record QaView(
            boolean ready,
            Boolean showOk,
            Boolean showSupported,
            String reason,
            String runtimeModel,
            boolean runtimeMatchesConfig,
            List<CheckView> checks,
            String note
    ) {
    }

    /**
     * 单项预检查明细。
     *
     * @param name   检查名（reachable / tags / modelInstalled / show）
     * @param ok     是否通过
     * @param detail 说明
     */
    public record CheckView(String name, boolean ok, String detail) {
    }

    /**
     * 一致性视图。
     *
     * @param configuredModel  配置模型
     * @param runtimeModel     运行时模型
     * @param consistent       两者是否一致
     * @param syncState        启动同步状态：{@code SKIPPED} / {@code ALIGNED} / {@code FAILED}
     * @param syncError        同步失败原因
     * @param switchPending    当前是否有模型切换正在执行
     * @param consistencyBroken 是否处于"回滚失败、无法自动恢复一致"的状态
     * @param consistencyError  一致性异常说明
     */
    public record ConsistencyView(
            String configuredModel,
            String runtimeModel,
            boolean consistent,
            String syncState,
            String syncError,
            boolean switchPending,
            boolean consistencyBroken,
            String consistencyError
    ) {
    }
}
