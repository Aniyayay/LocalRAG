package com.localrag.service;

import com.localrag.client.InternalAiClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Service;

/**
 * 启动时把 Python 运行时模型对齐到持久化配置（PHASE 6-D-2）。
 *
 * <p><b>解决问题</b>：Python 的模型来自环境变量/内置默认值，而用户的模型选择持久化在
 * {@code config/localrag.properties}。若不做对齐，重启后 Python 会回到默认模型，
 * 出现"配置里是 A、实际用 B"的静默不一致。</p>
 *
 * <p><b>为什么安全</b>：</p>
 * <ul>
 *   <li>Python 启动时的模型 = 环境变量 {@code LOCALRAG_OLLAMA_MODEL}（若设置）否则内置默认值；
 *       当配置模型与之相同时<b>完全跳过</b>（不发任何 HTTP 请求），因此绝大多数启动零额外开销；</li>
 *   <li>需要对齐时才调用 Python 的切换接口；Ollama 不可用时该方法失败，
 *       这里<b>只记录失败状态、绝不抛出</b>（{@link ApplicationRunner} 抛异常会导致启动失败，
 *       而 Ollama 不可用<b>不得</b>影响应用启动）；</li>
 *   <li>失败只影响 Q&amp;A READY 的判定（状态接口会给出"运行时模型与配置模型不一致"），
 *       不影响 Application READY 与文档管理。</li>
 * </ul>
 *
 * <p><b>执行顺序</b>：{@link Ordered#getOrder()} 返回 10，早于启动恢复（默认最低优先级）；
 * 两者没有数据依赖，顺序不影响正确性。</p>
 */
@Service
public class OllamaModelSyncService implements ApplicationRunner, Ordered {

    private static final Logger log = LoggerFactory.getLogger(OllamaModelSyncService.class);

    /** 无需对齐：配置模型已等于 Python 启动默认模型。 */
    public static final String STATE_SKIPPED = "SKIPPED";
    /** 已对齐：运行时模型已等于配置模型。 */
    public static final String STATE_ALIGNED = "ALIGNED";
    /** 对齐失败（Ollama 不可用、模型未安装等）。 */
    public static final String STATE_FAILED = "FAILED";

    private final OllamaConfigStore store;
    private final InternalAiClient aiClient;

    private volatile String syncState = STATE_SKIPPED;
    private volatile String syncError;
    private volatile String syncedModel;
    private volatile String syncedRuntimeModel;

    public OllamaModelSyncService(OllamaConfigStore store, InternalAiClient aiClient) {
        this.store = store;
        this.aiClient = aiClient;
    }

    /** 启动同步结论（同时供状态接口展示）。 */
    public record SyncOutcome(String state, String model, String runtimeModel, String error) {
    }

    @Override
    public int getOrder() {
        return 10;
    }

    /**
     * 启动钩子：<b>绝不</b>抛出异常（否则会导致整个应用启动失败）。
     */
    @Override
    public void run(ApplicationArguments args) {
        try {
            syncNow();
        } catch (RuntimeException ex) {
            syncState = STATE_FAILED;
            syncError = "启动模型对齐异常：" + ex.getMessage();
            log.warn("启动时对齐 Ollama 运行时模型失败（不影响应用启动）：{}", ex.getMessage());
        }
    }

    /**
     * 执行一次对齐（幂等；可被测试直接调用）。
     *
     * @return 本次对齐结论
     */
    public SyncOutcome syncNow() {
        OllamaSettings settings;
        try {
            settings = store.resolve();
        } catch (RuntimeException ex) {
            return recordFailure(null, "读取配置失败：" + ex.getMessage());
        }
        if (!settings.valid()) {
            return recordFailure(settings.model(),
                    "配置非法，未对齐运行时模型：" + String.join("；", settings.errors()));
        }

        String pythonStartupModel = environmentModelOrDefault();
        if (settings.model().equals(pythonStartupModel)) {
            syncState = STATE_SKIPPED;
            syncError = null;
            syncedModel = settings.model();
            syncedRuntimeModel = pythonStartupModel;
            log.debug("配置模型与 Python 启动默认模型一致（{}），跳过对齐", pythonStartupModel);
            return new SyncOutcome(syncState, syncedModel, syncedRuntimeModel, null);
        }

        try {
            String runtimeModel = aiClient.ollamaStatus().selectedModel();
            if (settings.model().equals(runtimeModel)) {
                syncState = STATE_ALIGNED;
                syncError = null;
                syncedModel = settings.model();
                syncedRuntimeModel = runtimeModel;
                log.info("运行时模型已等于配置模型（{}），无需切换", runtimeModel);
                return new SyncOutcome(syncState, syncedModel, syncedRuntimeModel, null);
            }
            aiClient.switchOllamaModel(settings.model());
            String afterSwitch = aiClient.ollamaStatus().selectedModel();
            if (settings.model().equals(afterSwitch)) {
                syncState = STATE_ALIGNED;
                syncError = null;
                syncedModel = settings.model();
                syncedRuntimeModel = afterSwitch;
                log.info("启动时已把运行时模型对齐到配置模型：{} → {}", runtimeModel, afterSwitch);
                return new SyncOutcome(syncState, syncedModel, syncedRuntimeModel, null);
            }
            return recordFailure(settings.model(),
                    "对齐后运行时模型仍为 " + afterSwitch + "（配置 " + settings.model() + "）");
        } catch (RuntimeException ex) {
            return recordFailure(settings.model(), "无法对齐运行时模型：" + ex.getMessage());
        }
    }

    /** 当前同步状态：SKIPPED / ALIGNED / FAILED。 */
    public String syncState() {
        return syncState;
    }

    /** 同步失败原因（成功或跳过时为 null）。 */
    public String syncError() {
        return syncError;
    }

    /** 最近一次同步涉及的配置模型。 */
    public String syncedModel() {
        return syncedModel;
    }

    /** 最近一次同步后观察到的运行时模型。 */
    public String syncedRuntimeModel() {
        return syncedRuntimeModel;
    }

    private SyncOutcome recordFailure(String model, String error) {
        syncState = STATE_FAILED;
        syncError = error;
        syncedModel = model;
        syncFailedWarn(error);
        return new SyncOutcome(syncState, model, syncedRuntimeModel, error);
    }

    private static void syncFailedWarn(String error) {
        log.warn("启动时对齐 Ollama 运行时模型失败（不影响应用启动，仅影响 Q&A READY）：{}", error);
    }

    /** Python 启动时使用的模型：环境变量优先，否则内置默认值（与 PHASE 6-D-1 一致）。 */
    private static String environmentModelOrDefault() {
        String fromEnv = System.getenv(OllamaConfigStore.ENV_MODEL);
        if (fromEnv != null && !fromEnv.isBlank()) {
            return fromEnv.trim();
        }
        return OllamaConfigStore.DEFAULT_MODEL;
    }
}
