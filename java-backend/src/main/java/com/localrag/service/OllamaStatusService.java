package com.localrag.service;

import com.localrag.client.InternalAiClient;
import com.localrag.client.InternalOllamaPrecheck;
import com.localrag.client.InternalOllamaStatus;
import com.localrag.client.exception.InternalAiConnectTimeoutException;
import com.localrag.client.exception.InternalAiConnectionException;
import com.localrag.client.exception.InternalAiException;
import com.localrag.client.exception.InternalAiHttpException;
import com.localrag.client.exception.InternalAiReadTimeoutException;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Ollama 状态聚合（PHASE 6-D-2，对应 {@code GET /api/ollama/status}）。
 *
 * <p><b>职责</b>：把 Python 的两个只读接口（{@code /internal/ollama/status}、
 * {@code /internal/ollama/precheck}）与本地配置事实合并成一份可直接展示的快照。</p>
 *
 * <p><b>Q&amp;A READY 判定</b>（必须同时满足，缺一即 false）：</p>
 * <ol>
 *   <li>本地配置合法（无 errors）；</li>
 *   <li>不存在未恢复的一致性异常（回滚失败后的状态）；</li>
 *   <li>Python 内部服务可用；</li>
 *   <li>Ollama 可连接（{@code reachable=true}）；</li>
 *   <li>模型列表读取成功（{@code models != null}，注意与"空列表"不同）；</li>
 *   <li>配置模型存在于已安装列表中；</li>
 *   <li>运行时模型与配置模型一致；</li>
 *   <li>{@code /api/show} 预检查通过（{@code qaReady=true} 且 {@code show} 项 ok）。</li>
 * </ol>
 *
 * <p>只要 {@code /api/tags} 成功就认定 Q&amp;A READY 是<b>错误</b>的实现，本类不做这种推断。</p>
 *
 * <p><b>与 Application READY 的关系</b>：无。本类只回答"问答能不能用"，
 * 不读写 {@link ReadinessState}，也不影响 {@code /api/index/status} 的 {@code ready}。</p>
 *
 * <p><b>失败隔离</b>：Python 不可用时仍返回 200，并在 {@code connection} 区块如实说明；
 * 状态接口本身绝不因为 Ollama/Python 故障而失败。</p>
 */
@Service
public class OllamaStatusService {

    private static final String PYTHON_UNAVAILABLE = "python_unavailable";
    private static final String PYTHON_TIMEOUT = "python_timeout";
    private static final String STATE_UNKNOWN = "UNKNOWN";

    private final OllamaConfigStore store;
    private final InternalAiClient aiClient;
    private final OllamaModelSwitchService switchService;
    private final OllamaModelSyncService syncService;

    public OllamaStatusService(OllamaConfigStore store,
                               InternalAiClient aiClient,
                               OllamaModelSwitchService switchService,
                               OllamaModelSyncService syncService) {
        this.store = store;
        this.aiClient = aiClient;
        this.switchService = switchService;
        this.syncService = syncService;
    }

    /**
     * 采集一次状态快照（从不抛出：任何上游失败都转化为字段说明）。
     */
    public OllamaStatusSnapshot snapshot() {
        OllamaSettings settings = store.resolve();

        InternalOllamaStatus pythonStatus = null;
        String pythonError = null;
        String pythonErrorKind = null;
        try {
            pythonStatus = aiClient.ollamaStatus();
        } catch (InternalAiHttpException ex) {
            pythonError = "内部 AI 服务返回 HTTP " + ex.getStatusCode();
            pythonErrorKind = PYTHON_UNAVAILABLE;
        } catch (InternalAiException ex) {
            pythonError = ex.getMessage();
            pythonErrorKind = isTimeout(ex) ? PYTHON_TIMEOUT : PYTHON_UNAVAILABLE;
        }

        InternalOllamaPrecheck precheck = null;
        String precheckError = null;
        if (pythonStatus != null) {
            try {
                precheck = aiClient.ollamaPrecheck();
            } catch (InternalAiException ex) {
                precheckError = ex.getMessage();
            }
        }

        OllamaStatusSnapshot.ConfigView configView = new OllamaStatusSnapshot.ConfigView(
                settings.baseUrl(),
                settings.model(),
                settings.proxyMode(),
                settings.proxySource(),
                settings.baseUrlSource(),
                settings.modelSource(),
                settings.configPath(),
                settings.fileExists(),
                settings.valid(),
                settings.errors(),
                settings.warnings());

        boolean pythonAvailable = pythonStatus != null;
        boolean reachable = pythonAvailable && Boolean.TRUE.equals(pythonStatus.reachable());
        String state = pythonAvailable ? pythonStatus.state() : STATE_UNKNOWN;
        String version = pythonAvailable ? pythonStatus.version() : null;
        String connectionReason = pythonAvailable ? pythonStatus.reason() : pythonError;
        String connectionErrorKind = pythonAvailable ? pythonStatus.errorKind() : pythonErrorKind;

        OllamaStatusSnapshot.ConnectionView connectionView = new OllamaStatusSnapshot.ConnectionView(
                pythonAvailable, reachable, state, version, connectionReason, connectionErrorKind);

        List<InternalOllamaStatus.OllamaModelInfo> modelList = pythonAvailable ? pythonStatus.models() : null;
        boolean listAvailable = modelList != null;
        Integer modelCount = null;
        List<String> installed = null;
        Boolean configuredModelExists = null;
        if (listAvailable) {
            installed = new ArrayList<>();
            for (InternalOllamaStatus.OllamaModelInfo model : modelList) {
                if (model != null && model.name() != null && !model.name().isBlank()) {
                    installed.add(model.name());
                }
            }
            modelCount = pythonStatus.modelCount() != null ? pythonStatus.modelCount() : installed.size();
            configuredModelExists = installed.contains(settings.model());
        }

        OllamaStatusSnapshot.ModelsView modelsView = new OllamaStatusSnapshot.ModelsView(
                listAvailable, modelCount, installed, configuredModelExists);

        String runtimeModel = pythonAvailable ? pythonStatus.selectedModel() : null;
        boolean runtimeMatchesConfig = runtimeModel != null && runtimeModel.equals(settings.model());

        Boolean showOk = null;
        List<OllamaStatusSnapshot.CheckView> checks = new ArrayList<>();
        String note = null;
        Boolean showSupported = null;
        if (precheck != null) {
            showSupported = precheck.showSupported();
            note = precheck.note();
            if (precheck.checks() != null) {
                for (InternalOllamaPrecheck.PrecheckItem item : precheck.checks()) {
                    if (item == null || item.name() == null) {
                        continue;
                    }
                    boolean ok = Boolean.TRUE.equals(item.ok());
                    checks.add(new OllamaStatusSnapshot.CheckView(item.name(), ok, item.detail()));
                    if ("show".equals(item.name())) {
                        showOk = ok;
                    }
                }
            }
        }

        String qaReason = firstBlockingReason(settings, pythonAvailable, pythonError, reachable,
                connectionReason, listAvailable, pythonAvailable ? pythonStatus.reason() : null,
                configuredModelExists, runtimeModel, runtimeMatchesConfig, precheck, precheckError, showOk);
        boolean qaReady = qaReason == null;

        OllamaStatusSnapshot.QaView qaView = new OllamaStatusSnapshot.QaView(
                qaReady, showOk, showSupported, qaReason, runtimeModel, runtimeMatchesConfig, checks, note);

        OllamaStatusSnapshot.ConsistencyView consistencyView = new OllamaStatusSnapshot.ConsistencyView(
                settings.model(),
                runtimeModel,
                runtimeMatchesConfig,
                syncService.syncState(),
                syncService.syncError(),
                switchService.switchPending(),
                switchService.consistencyBroken(),
                switchService.consistencyError());

        return new OllamaStatusSnapshot(
                configView, connectionView, modelsView, qaView, consistencyView, Instant.now().toString());
    }

    /**
     * 返回"第一条阻止 Q&amp;A READY 的原因"；全部通过时返回 {@code null}。
     *
     * <p>顺序即排查顺序：配置 → 一致性异常 → Python → Ollama 可达 → 模型列表 → 模型存在 →
     * 运行时一致 → 预检查 → show。</p>
     */
    private String firstBlockingReason(
            OllamaSettings settings,
            boolean pythonAvailable,
            String pythonError,
            boolean reachable,
            String connectionReason,
            boolean listAvailable,
            String pythonReason,
            Boolean configuredModelExists,
            String runtimeModel,
            boolean runtimeMatchesConfig,
            InternalOllamaPrecheck precheck,
            String precheckError,
            Boolean showOk) {

        if (!settings.valid()) {
            return "Ollama 配置非法：" + String.join("；", settings.errors());
        }
        if (switchService.consistencyBroken()) {
            return "运行时与持久化配置无法恢复一致：" + switchService.consistencyError();
        }
        if (!pythonAvailable) {
            return "内部 AI 服务不可用：" + pythonError;
        }
        if (!reachable) {
            return connectionReason == null ? "Ollama 不可连接" : connectionReason;
        }
        if (!listAvailable) {
            return "模型列表读取失败" + (pythonReason == null ? "" : "：" + pythonReason);
        }
        if (!Boolean.TRUE.equals(configuredModelExists)) {
            return "已连接，但配置的模型 " + settings.model() + " 不在已安装列表中（本应用不会自动下载模型）";
        }
        if (!runtimeMatchesConfig) {
            return "运行时模型（" + runtimeModel + "）与配置模型（" + settings.model() + "）不一致";
        }
        if (precheck == null) {
            return "Q&A 预检查失败" + (precheckError == null ? "" : "：" + precheckError);
        }
        if (!Boolean.TRUE.equals(precheck.qaReady())) {
            return precheck.reason() == null ? "Q&A 预检查未通过" : precheck.reason();
        }
        if (!Boolean.TRUE.equals(showOk)) {
            return "/api/show 预检查未通过（无法确认模型信息）";
        }
        return null;
    }

    private static boolean isTimeout(InternalAiException ex) {
        return ex instanceof InternalAiConnectTimeoutException
                || ex instanceof InternalAiReadTimeoutException
                || ex instanceof InternalAiConnectionException && containsTimeout(ex);
    }

    private static boolean containsTimeout(InternalAiException ex) {
        String message = Objects.toString(ex.getMessage(), "").toLowerCase();
        return message.contains("超时") || message.contains("timeout");
    }
}
