package com.localrag.service;

import com.localrag.client.InternalAiClient;
import com.localrag.client.RebuildIndexRequest;
import com.localrag.client.RebuildIndexResponse;
import com.localrag.model.DocumentRecord;
import com.localrag.model.DocumentStatus;
import com.localrag.repository.DocumentRepository;
import com.localrag.service.exception.DocumentNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 启动恢复器：在应用启动后收敛 SQLite 中的未完成状态，并用 READY 文档重建 Python 索引。
 *
 * <p>执行顺序（固定，不可跳步）：
 * <ol>
 *   <li>先把业务就绪状态置为未就绪，业务门闸随即拒绝 {@code /api/**} 请求；</li>
 *   <li>DELETING 文档逐条幂等续删（复用 {@link DocumentService#delete(String)}，
 *       即"索引 → 数据库记录 → 本地文件"的既有顺序）；</li>
 *   <li>PENDING 文档收敛为 FAILED 并写入原因（不动其他状态）；</li>
 *   <li>用 {@link IndexRebuildAssembler} + {@link InternalAiClient#rebuildIndex}
 *       对 READY 文档执行一次全量重建（空集合同样执行空索引重建）；</li>
 *   <li>按结果更新业务就绪状态：索引重建失败或 PENDING 收敛失败保持未就绪；
 *       仅遗留 DELETING 续删失败时进入降级（索引本身正确，允许业务开放但记录原因）。</li>
 * </ol>
 *
 * <p>重试策略：本阶段不做自动重试、不建后台线程；失败原因记录在日志与
 * {@link RecoveryReport} 中，下一次应用启动时重新执行恢复流程。</p>
 *
 * <p>幂等：{@link #run(ApplicationArguments)} 通过 {@link AtomicBoolean} 保证一次启动
 * 只执行一次恢复，重复触发不会重复全量重建。</p>
 */
@Service
public class StartupRecoveryService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StartupRecoveryService.class);

    /** PENDING 收敛时写入 documents.error_message 的原因说明。 */
    static final String PENDING_FAILED_REASON =
            "启动恢复：应用启动时该文档仍处于 PENDING（上次处理未完成），已收敛为 FAILED，可删除后重新上传";

    private final DocumentRepository documents;
    private final DocumentService documentService;
    private final IndexRebuildAssembler assembler;
    private final InternalAiClient aiClient;
    private final ReadinessState readiness;
    private final AtomicBoolean executed = new AtomicBoolean(false);

    /** 恢复阶段（与真实执行进度同步，供状态查询展示）。 */
    private volatile RecoveryPhase phase = RecoveryPhase.NOT_STARTED;
    /** 最近一次恢复结果快照（进程内保留，供状态查询读取）。 */
    private volatile RecoveryReport lastReport;

    public StartupRecoveryService(DocumentRepository documents,
                                  DocumentService documentService,
                                  IndexRebuildAssembler assembler,
                                  InternalAiClient aiClient,
                                  ReadinessState readiness) {
        this.documents = documents;
        this.documentService = documentService;
        this.assembler = assembler;
        this.aiClient = aiClient;
        this.readiness = readiness;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!executed.compareAndSet(false, true)) {
            log.warn("启动恢复已执行过，忽略重复触发（本次不会重复全量重建）");
            return;
        }
        RecoveryReport report = recover();
        if (report.ready() && !report.degraded()) {
            log.info("启动恢复完成：DELETING 续删 {} 个、PENDING 收敛 {} 个、重建索引 {} 个文档 / {} 个 Chunk",
                    report.deletedDocuments(), report.convergedPendingDocuments(),
                    report.readyDocuments(), report.chunkCount());
        } else if (report.ready()) {
            log.warn("启动恢复完成但处于降级状态：{}", report.reason());
        } else {
            log.error("启动恢复失败，业务保持未就绪：{}", report.reason());
        }
    }

    /**
     * 执行一次完整恢复（不加"一次启动只执行一次"的守卫，供测试与后续阶段复用）。
     *
     * <p>进入时立即把业务就绪状态置为未就绪，因此任何并发业务请求都会被门闸拒绝，
     * 不会与全量重建竞争。</p>
     */
    public RecoveryReport recover() {
        readiness.markNotReady("启动恢复进行中");

        List<String> deletingFailures = new ArrayList<>();
        List<String> pendingFailures = new ArrayList<>();

        phase = RecoveryPhase.RECOVERING_DELETING;
        int deletedDocuments = recoverDeletingDocuments(deletingFailures);
        phase = RecoveryPhase.RECOVERING_PENDING;
        int convergedPending = convergePendingDocuments(pendingFailures);
        phase = RecoveryPhase.REBUILDING_INDEX;
        RebuildOutcome rebuild = rebuildReadyIndex();

        boolean indexOk = rebuild.ok();
        boolean pendingOk = pendingFailures.isEmpty();
        boolean deletingOk = deletingFailures.isEmpty();

        if (!indexOk) {
            readiness.markNotReady("启动恢复失败：索引重建未成功（" + rebuild.error() + "）");
        } else if (!pendingOk) {
            readiness.markNotReady("启动恢复失败：PENDING 文档收敛失败（"
                    + String.join("；", pendingFailures) + "）");
        } else if (!deletingOk) {
            readiness.markDegraded("启动恢复完成，但存在 " + deletingFailures.size()
                    + " 个 DELETING 文档续删失败（" + String.join("；", deletingFailures)
                    + "）；这些文档已被排除在索引之外，可在后续启动中再次尝试");
        } else {
            readiness.markReady();
        }

        phase = (indexOk && pendingOk) ? RecoveryPhase.COMPLETED : RecoveryPhase.FAILED;

        RecoveryReport report = new RecoveryReport(
                deletedDocuments,
                convergedPending,
                rebuild.documentCount(),
                rebuild.chunkCount(),
                indexOk,
                List.copyOf(deletingFailures),
                List.copyOf(pendingFailures),
                rebuild.error(),
                readiness.isReady(),
                readiness.isDegraded(),
                readiness.reason(),
                indexOk && pendingOk && deletingOk,
                Instant.now().toString());
        lastReport = report;
        return report;
    }

    /** 当前恢复阶段（NOT_STARTED / RECOVERING_* / COMPLETED / FAILED）。 */
    public RecoveryPhase currentPhase() {
        return phase;
    }

    /** 最近一次恢复结果；尚未执行过恢复时为 null。 */
    public RecoveryReport lastReport() {
        return lastReport;
    }

    // ---------- 阶段 2：DELETING 续删 ----------

    private int recoverDeletingDocuments(List<String> failures) {
        List<DocumentRecord> deletingDocuments;
        try {
            deletingDocuments = documents.findByStatus(DocumentStatus.DELETING);
        } catch (RuntimeException e) {
            failures.add("查询 DELETING 文档失败: " + shortMessage(e));
            log.warn("启动恢复：查询 DELETING 文档失败，跳过该阶段: {}", shortMessage(e));
            return 0;
        }

        int deleted = 0;
        for (DocumentRecord document : deletingDocuments) {
            try {
                // 复用业务删除流程：Python 索引 → 数据库记录 → 本地文件，顺序与上传/删除一致。
                documentService.delete(document.id());
                deleted++;
                log.info("启动恢复：DELETING 文档 {} 续删完成", document.id());
            } catch (DocumentNotFoundException e) {
                // 记录已不存在（例如上次已删到数据库但未删文件）：幂等视为完成，
                // 文件清理由 DocumentService 内部按 file_path 处理，此处不再重复。
                deleted++;
                log.info("启动恢复：DELETING 文档 {} 已不存在，视为续删完成", document.id());
            } catch (RuntimeException e) {
                String failure = document.id() + ": " + shortMessage(e);
                failures.add(failure);
                log.warn("启动恢复：DELETING 文档续删失败，保留原状态与文件待下次启动重试 {}", failure);
            }
        }
        return deleted;
    }

    // ---------- 阶段 3：PENDING 收敛 ----------

    private int convergePendingDocuments(List<String> failures) {
        List<DocumentRecord> pendingDocuments;
        try {
            pendingDocuments = documents.findByStatus(DocumentStatus.PENDING);
        } catch (RuntimeException e) {
            failures.add("查询 PENDING 文档失败: " + shortMessage(e));
            log.warn("启动恢复：查询 PENDING 文档失败: {}", shortMessage(e));
            return 0;
        }

        int converged = 0;
        for (DocumentRecord document : pendingDocuments) {
            try {
                int updated = documents.updateStatus(document.id(), DocumentStatus.FAILED,
                        PENDING_FAILED_REASON, Instant.now().toString());
                if (updated == 1) {
                    converged++;
                    log.info("启动恢复：PENDING 文档 {} 已收敛为 FAILED", document.id());
                } else {
                    failures.add(document.id() + ": 状态更新影响行数为 " + updated);
                    log.warn("启动恢复：PENDING 文档 {} 状态更新未生效（影响行数 {}）",
                            document.id(), updated);
                }
            } catch (RuntimeException e) {
                failures.add(document.id() + ": " + shortMessage(e));
                log.warn("启动恢复：PENDING 文档 {} 收敛失败: {}", document.id(), shortMessage(e));
            }
        }
        return converged;
    }

    // ---------- 阶段 4：READY 全量重建 ----------

    private RebuildOutcome rebuildReadyIndex() {
        RebuildIndexRequest request;
        try {
            request = assembler.buildReadyRequest();
        } catch (RuntimeException e) {
            log.warn("启动恢复：重建请求组装失败: {}", shortMessage(e));
            return new RebuildOutcome(false, 0, 0, "数据组装失败: " + shortMessage(e));
        }

        int expectedDocuments = request.documents().size();
        int expectedChunks = request.documents().stream()
                .mapToInt(document -> document.chunks().size())
                .sum();

        RebuildIndexResponse response;
        try {
            response = aiClient.rebuildIndex(request);
        } catch (RuntimeException e) {
            log.warn("启动恢复：调用内部 AI 服务重建索引失败: {}", shortMessage(e));
            return new RebuildOutcome(false, expectedDocuments, expectedChunks,
                    "调用内部 AI 服务失败: " + shortMessage(e));
        }

        phase = RecoveryPhase.VERIFYING;
        String mismatch = validateRebuildResponse(response, expectedDocuments, expectedChunks);
        if (mismatch != null) {
            log.warn("启动恢复：重建结果与预期不一致: {}", mismatch);
            return new RebuildOutcome(false, expectedDocuments, expectedChunks, mismatch);
        }
        return new RebuildOutcome(true, expectedDocuments, expectedChunks, null);
    }

    /**
     * 校验重建响应是否与本地数据一致，返回 null 表示一致。
     *
     * <p>校验项：文档数、Chunk 数、index 快照中的计数、faiss/bm25 就绪标志与
     * index_built。任何不一致都视为重建失败，不把"看似成功"的响应当成成功。</p>
     */
    private String validateRebuildResponse(RebuildIndexResponse response,
                                           int expectedDocuments,
                                           int expectedChunks) {
        if (response == null) {
            return "内部 AI 服务返回空响应";
        }
        if (response.documentCount() == null || response.documentCount() != expectedDocuments) {
            return "文档数不一致（预期 " + expectedDocuments + "，实际 " + response.documentCount() + "）";
        }
        if (response.chunkCount() == null || response.chunkCount() != expectedChunks) {
            return "Chunk 数不一致（预期 " + expectedChunks + "，实际 " + response.chunkCount() + "）";
        }
        if (response.index() == null) {
            return "响应缺少索引状态";
        }
        if (response.index().chunkCount() == null || response.index().chunkCount() != expectedChunks) {
            return "索引状态 Chunk 数不一致（预期 " + expectedChunks
                    + "，实际 " + response.index().chunkCount() + "）";
        }
        boolean expectedReady = expectedChunks > 0;
        if (response.index().faissReady() == null || response.index().faissReady() != expectedReady) {
            return "FAISS 就绪标志与预期不符（预期 " + expectedReady + "）";
        }
        if (response.index().bm25Ready() == null || response.index().bm25Ready() != expectedReady) {
            return "BM25 就绪标志与预期不符（预期 " + expectedReady + "）";
        }
        if (!Boolean.TRUE.equals(response.index().indexBuilt())) {
            return "索引未标记为已构建";
        }
        return null;
    }

    private static String shortMessage(Throwable throwable) {
        if (throwable == null) {
            return "未知错误";
        }
        String message = throwable.getMessage();
        String text = message == null || message.isBlank()
                ? throwable.getClass().getSimpleName()
                : message;
        return text.length() <= 300 ? text : text.substring(0, 300) + "...";
    }

    /** 重建阶段的结果（内部使用）。 */
    private record RebuildOutcome(boolean ok, int documentCount, int chunkCount, String error) {
    }

    /**
     * 一次启动恢复的结果快照（不落库，供日志与状态查询接口读取）。
     *
     * @param deletedDocuments          DELETING 续删成功的文档数
     * @param convergedPendingDocuments PENDING 成功收敛为 FAILED 的文档数
     * @param readyDocuments            本次重建纳入的 READY 文档数
     * @param chunkCount                本次重建纳入的 Chunk 总数
     * @param indexOk                   索引重建是否成功且计数一致
     * @param deletingFailures          DELETING 续删失败清单（文档 id + 原因）
     * @param pendingFailures           PENDING 收敛失败清单
     * @param rebuildError              索引重建失败原因（成功时为 null）
     * @param ready                     恢复结束后的业务就绪状态
     * @param degraded                  恢复结束后的降级标志
     * @param reason                    恢复结束后的状态说明
     * @param success                   本次恢复是否全部步骤均成功（含 DELETING 清理）；
     *                                  存在 DELETING 失败时为 false，即使业务已降级可用
     * @param finishedAt                本次恢复完成时间（ISO-8601）
     */
    public record RecoveryReport(
            int deletedDocuments,
            int convergedPendingDocuments,
            int readyDocuments,
            int chunkCount,
            boolean indexOk,
            List<String> deletingFailures,
            List<String> pendingFailures,
            String rebuildError,
            boolean ready,
            boolean degraded,
            String reason,
            boolean success,
            String finishedAt
    ) {
    }

    /**
     * 恢复阶段（与 {@link StartupRecoveryService#currentPhase()} 的真实执行进度一致）。
     */
    public enum RecoveryPhase {
        /** 尚未开始（应用刚启动、恢复器未执行）。 */
        NOT_STARTED,
        /** 正在处理 DELETING 文档续删。 */
        RECOVERING_DELETING,
        /** 正在把 PENDING 文档收敛为 FAILED。 */
        RECOVERING_PENDING,
        /** 正在调用 Python 执行全量索引重建。 */
        REBUILDING_INDEX,
        /** 正在校验重建结果与本地数据是否一致。 */
        VERIFYING,
        /** 恢复流程正常结束（索引可用）。 */
        COMPLETED,
        /** 恢复流程失败（索引不可用，业务保持未就绪）。 */
        FAILED
    }
}
