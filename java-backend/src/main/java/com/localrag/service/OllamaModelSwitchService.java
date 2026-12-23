package com.localrag.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.localrag.client.InternalAiClient;
import com.localrag.client.InternalOllamaModelSwitchResult;
import com.localrag.client.exception.InternalAiException;
import com.localrag.client.exception.InternalAiHttpException;
import com.localrag.service.exception.OllamaConsistencyException;
import com.localrag.service.exception.OllamaModelNotFoundException;
import com.localrag.service.exception.OllamaModelValidationException;
import com.localrag.service.exception.OllamaPersistenceException;
import com.localrag.service.exception.OllamaSwitchBusyException;
import com.localrag.service.exception.OllamaUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Ollama 模型切换的一致性协调器（PHASE 6-D-2）。
 *
 * <p><b>一致性处理流程</b>（每一步都记录原模型、新模型、运行时状态与持久化结果）：</p>
 * <ol>
 *   <li><b>校验</b>目标模型名（非空、无空白、长度上限）→ 失败 400；</li>
 *   <li><b>互斥</b>：取进程内公平锁（最多等 30 s），拿不到直接 409，<b>不</b>并发交错改配置；</li>
 *   <li><b>快照</b>：读取当前生效配置模型（旧模型），并尽力读取 Python 运行时模型；</li>
 *   <li><b>运行时切换</b>：调用 Python {@code PUT /internal/ollama/model}。
 *       失败时<b>不写配置</b>（Python 自身保证运行时保持旧模型），直接映射为
 *       422（模型未安装）/ 409（不支持）/ 503（不可用）/ 502（交互失败）；</li>
 *   <li><b>持久化</b>：原子写入配置文件（临时文件 + ATOMIC_MOVE，保留其他键）；</li>
 *   <li><b>失败回滚</b>：持久化失败时，把运行时与配置文件都回滚到旧模型；
 *       回滚成功 → 500 {@code CONFIG_PERSIST_FAILED}（明确"已回滚"）；
 *       回滚失败 → 500 {@code CONSISTENCY_BROKEN} 并置位"一致性异常"，
 *       此后 {@code GET /api/ollama/status} 的 Q&amp;A READY 强制为 false；</li>
 *   <li><b>双重核验</b>（返回成功前必须成立）：重新从磁盘读取配置文件必须等于目标模型；
 *       独立查询 Python 状态（不可用时退回 Python 切换响应自述）必须等于目标模型。
 *       任一不符即进入回滚；</li>
 *   <li><b>返回 200</b>，携带 {@code model / previousModel / runtimeModel / runtimeObservedBy /
 *       persistedModel / persisted / verified / configPath} 作为"一致性证据"。</li>
 * </ol>
 *
 * <p><b>不引入</b>事务框架、消息队列或分布式一致性机制：本流程只涉及"一个进程内模型 + 一个本地文件"，
 * 用单把锁 + 事后核验即可闭环。</p>
 */
@Service
public class OllamaModelSwitchService {

    private static final Logger log = LoggerFactory.getLogger(OllamaModelSwitchService.class);

    /** 等待另一路切换完成的最长时间（秒）。 */
    private static final long LOCK_TIMEOUT_SECONDS = 30L;

    /** 运行时模型证据来源：独立状态查询。 */
    public static final String OBSERVED_BY_STATUS = "status";
    /** 运行时模型证据来源：Python 切换响应自述。 */
    public static final String OBSERVED_BY_SWITCH_RESPONSE = "switch-response";

    private final OllamaConfigStore store;
    private final InternalAiClient aiClient;
    private final ObjectMapper objectMapper;
    private final ReentrantLock lock = new ReentrantLock(true);

    private volatile boolean consistencyBroken;
    private volatile String consistencyError;

    public OllamaModelSwitchService(OllamaConfigStore store,
                                    InternalAiClient aiClient,
                                    ObjectMapper objectMapper) {
        this.store = store;
        this.aiClient = aiClient;
        this.objectMapper = objectMapper;
    }

    /**
     * {@code PUT /api/ollama/model} 请求体。
     *
     * @param model 目标模型名
     */
    public record ModelSwitchRequest(String model) {
    }

    /**
     * 切换结果（同时作为对外响应体，包含一致性证据）。
     *
     * @param model            目标模型（切换后配置模型）
     * @param previousModel    切换前的配置模型
     * @param runtimeModel     切换后 Python 运行时模型
     * @param runtimeObservedBy 运行时模型的证据来源：status / switch-response
     * @param persistedModel   切换后配置文件中的模型
     * @param persisted        是否已持久化
     * @param verified         运行时与持久化是否都被核验为等于目标模型
     * @param configPath       配置文件绝对路径
     * @param warnings         非阻断提示
     */
    public record ModelSwitchResult(
            String model,
            String previousModel,
            String runtimeModel,
            String runtimeObservedBy,
            String persistedModel,
            boolean persisted,
            boolean verified,
            String configPath,
            List<String> warnings
    ) {
    }

    /** 是否处于"回滚失败、无法自动恢复一致"的状态。 */
    public boolean consistencyBroken() {
        return consistencyBroken;
    }

    /** 一致性异常说明（未异常时为 null）。 */
    public String consistencyError() {
        return consistencyError;
    }

    /** 当前是否有切换正在进行。 */
    public boolean switchPending() {
        return lock.isLocked();
    }

    /**
     * 执行一次模型切换（完整一致性流程见类注释）。
     */
    public ModelSwitchResult switchTo(String requestedModel) {
        String target;
        try {
            target = OllamaConfigStore.normalizeModel(requestedModel);
        } catch (IllegalArgumentException ex) {
            throw new OllamaModelValidationException(ex.getMessage());
        }

        boolean acquired;
        try {
            acquired = lock.tryLock(LOCK_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new OllamaSwitchBusyException("模型切换被中断，请稍后重试");
        }
        if (!acquired) {
            throw new OllamaSwitchBusyException(
                    "另一个模型切换正在进行中（等待超过 " + LOCK_TIMEOUT_SECONDS + " 秒），请稍后重试");
        }
        try {
            return doSwitch(target);
        } finally {
            lock.unlock();
        }
    }

    private ModelSwitchResult doSwitch(String target) {
        OllamaSettings settings = store.resolve();
        if (!settings.valid()) {
            throw new OllamaUnavailableException(
                    "Ollama 配置非法，无法切换模型：" + String.join("；", settings.errors()));
        }
        String previousModel = settings.model();
        String runtimeBefore = queryRuntimeModelSafely();
        log.info("模型切换开始：{} → {}（切换前运行时模型={}）", previousModel, target, runtimeBefore);

        // ---- 1) 运行时切换（失败不改配置）----
        InternalOllamaModelSwitchResult pythonResult;
        try {
            pythonResult = aiClient.switchOllamaModel(target);
        } catch (InternalAiHttpException ex) {
            throw translateUpstreamFailure(ex);
        } catch (InternalAiException ex) {
            throw new OllamaUnavailableException(
                    "无法连接内部 AI 服务，模型未切换（仍为 " + previousModel + "）：" + ex.getMessage(), ex);
        }
        log.info("运行时模型已切换：{} → {}（Python 自述 previousModel={}）",
                previousModel, pythonResult.model(), pythonResult.previousModel());

        // ---- 2) 持久化 ----
        try {
            store.persistModel(target);
        } catch (IOException | RuntimeException ex) {
            throw handlePersistenceFailure(previousModel, target, ex, "写入配置文件失败");
        }

        // ---- 3) 双重核验 ----
        String persistedModel;
        try {
            persistedModel = store.readPersistedModel();
        } catch (RuntimeException ex) {
            throw handlePersistenceFailure(previousModel, target, ex, "读取配置文件核验失败");
        }
        if (!target.equals(persistedModel)) {
            throw handlePersistenceFailure(previousModel, target,
                    new IllegalStateException("配置文件中的模型为 " + persistedModel), "持久化核验不一致");
        }

        String observedRuntime = queryRuntimeModelSafely();
        String runtimeModel = observedRuntime != null ? observedRuntime : pythonResult.model();
        String observedBy = observedRuntime != null ? OBSERVED_BY_STATUS : OBSERVED_BY_SWITCH_RESPONSE;
        if (!target.equals(runtimeModel)) {
            throw handlePersistenceFailure(previousModel, target,
                    new IllegalStateException("运行时模型为 " + runtimeModel), "运行时核验不一致");
        }

        // ---- 4) 成功：清除历史一致性异常 ----
        consistencyBroken = false;
        consistencyError = null;
        log.info("模型切换完成并核验通过：配置={} 运行时={}（证据来源 {}）", persistedModel, runtimeModel, observedBy);

        return new ModelSwitchResult(
                target,
                previousModel,
                runtimeModel,
                observedBy,
                persistedModel,
                true,
                true,
                store.configPath().toString(),
                List.copyOf(settings.warnings()));
    }

    /**
     * 持久化（或核验）失败后的统一处置：回滚运行时与配置文件。
     *
     * @return 供调用方抛出的异常（永不返回 null）
     */
    private RuntimeException handlePersistenceFailure(String previousModel, String target,
                                                      Exception cause, String stage) {
        RollbackResult rollback = rollbackTo(previousModel);
        String detail = stage + "：" + cause.getMessage()
                + "；目标模型=" + target + "，回滚目标=" + previousModel
                + "，回滚结果：运行时=" + (rollback.pythonOk() ? "已恢复" : "恢复失败")
                + "，配置文件=" + (rollback.fileOk() ? "已恢复" : "恢复失败");
        if (rollback.fullySucceeded()) {
            consistencyBroken = false;
            consistencyError = null;
            log.warn("模型切换未完成，已回滚到 {}。{}", previousModel, detail);
            return new OllamaPersistenceException(
                    "模型切换未完成（已回滚到 " + previousModel + "）。" + detail, true, cause);
        }
        consistencyBroken = true;
        consistencyError = detail + (rollback.detail().isBlank() ? "" : "；" + rollback.detail());
        log.error("模型切换失败且回滚失败，运行时与持久化可能不一致。{}", consistencyError);
        return new OllamaConsistencyException(
                "运行时模型与持久化配置无法恢复一致，Q&A 已判定为不可用。请检查 Ollama 与配置文件后重试。"
                        + detail, cause);
    }

    private record RollbackResult(boolean pythonOk, boolean fileOk, String detail) {
        boolean fullySucceeded() {
            return pythonOk && fileOk;
        }
    }

    /** 尽力把运行时与配置文件都恢复到旧模型（两项独立尽力，不因一项失败跳过另一项）。 */
    private RollbackResult rollbackTo(String previousModel) {
        boolean pythonOk = true;
        boolean fileOk;
        List<String> details = new ArrayList<>();
        try {
            aiClient.switchOllamaModel(previousModel);
        } catch (RuntimeException ex) {
            pythonOk = false;
            details.add("运行时回滚异常：" + ex.getMessage());
        }
        try {
            // 以"生效配置模型"为准判断是否还需要写文件：
            //  - 若失败发生在写入之前（文件未被改动），生效模型仍是旧模型，无需也不应再写；
            //  - 若写入已成功但后续核验失败，则必须把文件改回旧模型。
            if (!previousModel.equals(store.resolve().model())) {
                store.persistModel(previousModel);
            }
            fileOk = previousModel.equals(store.resolve().model());
            if (!fileOk) {
                details.add("配置文件回滚后生效模型仍不是 " + previousModel);
            }
        } catch (IOException | RuntimeException ex) {
            fileOk = false;
            details.add("配置文件回滚异常：" + ex.getMessage());
        }
        return new RollbackResult(pythonOk, fileOk, String.join("；", details));
    }

    /** 查询 Python 运行时模型；任何失败都返回 {@code null}（不抛异常、不阻断主流程）。 */
    String queryRuntimeModelSafely() {
        try {
            return aiClient.ollamaStatus().selectedModel();
        } catch (RuntimeException ex) {
            log.debug("查询 Ollama 运行时模型失败：{}", ex.getMessage());
            return null;
        }
    }

    /** 把 Python 返回的 422/409/503/502 映射为领域异常，保留可读原因。 */
    private RuntimeException translateUpstreamFailure(InternalAiHttpException ex) {
        int status = ex.getStatusCode();
        String detail = extractUpstreamDetail(ex);
        String suffix = detail.isBlank() ? "" : "：" + detail;
        return switch (status) {
            case 422 -> new OllamaModelNotFoundException("目标模型未安装或不可用，模型未切换" + suffix);
            case 409 -> new OllamaSwitchBusyException("内部服务拒绝切换模型" + suffix);
            case 503 -> new OllamaUnavailableException("Ollama 不可用，模型未切换" + suffix);
            default -> new OllamaUnavailableException("与 Ollama 交互失败，模型未切换" + suffix);
        };
    }

    /** 从 Python 的错误响应体中提取 {@code detail} 字段（缺失时返回空串）。 */
    private String extractUpstreamDetail(InternalAiHttpException ex) {
        Throwable cause = ex.getCause();
        if (!(cause instanceof RestClientResponseException responseException)) {
            return "";
        }
        String body = responseException.getResponseBodyAsString();
        if (body == null || body.isBlank()) {
            return "";
        }
        try {
            JsonNode node = objectMapper.readTree(body);
            JsonNode detail = node.get("detail");
            return detail == null || detail.isNull() ? "" : detail.asText("");
        } catch (IOException | RuntimeException ignored) {
            return "";
        }
    }
}
