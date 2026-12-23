package com.localrag.service;

import com.localrag.client.IndexStatus;
import com.localrag.client.InternalAiClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 索引与恢复状态的只读查询服务（{@code GET /api/index/status} 的数据来源）。
 *
 * <p>职责边界：
 * <ul>
 *   <li>业务状态只读 {@link ReadinessState}，不根据 Python 的 {@code index_built} 推断；</li>
 *   <li>索引统计只取 Python {@code GET /internal/index/status} 的真实返回；</li>
 *   <li>恢复明细只取 {@link StartupRecoveryService} 最近一次执行结果；</li>
 *   <li>本类**不修改**任何状态：不触发恢复、不重试、不写数据库、不改 ReadinessState。</li>
 * </ul>
 *
 * <p>Python 不可用时：{@code indexAvailable=false}、统计字段为 null、{@code indexError}
 * 携带通信失败原因，但**不影响** Java 的就绪状态与接口可访问性。</p>
 */
@Service
public class IndexStatusService {

    private static final Logger log = LoggerFactory.getLogger(IndexStatusService.class);

    private final ReadinessState readiness;
    private final StartupRecoveryService recoveryService;
    private final InternalAiClient aiClient;

    public IndexStatusService(ReadinessState readiness,
                              StartupRecoveryService recoveryService,
                              InternalAiClient aiClient) {
        this.readiness = readiness;
        this.recoveryService = recoveryService;
        this.aiClient = aiClient;
    }

    /** 组装当前状态快照（只读）。 */
    public IndexStatusSnapshot snapshot() {
        IndexStatus indexStatus = null;
        String indexError = null;
        try {
            indexStatus = aiClient.indexStatus();
        } catch (RuntimeException e) {
            indexError = shortMessage(e);
            log.warn("查询 Python 索引状态失败（不影响就绪状态）: {}", indexError);
        }

        StartupRecoveryService.RecoveryReport report = recoveryService.lastReport();
        return new IndexStatusSnapshot(
                statusOf(readiness),
                readiness.isReady(),
                readiness.isDegraded(),
                readiness.reason(),
                readiness.updatedAt(),
                recoveryService.currentPhase().name(),
                report == null ? null : report.success(),
                report == null ? null : report.finishedAt(),
                indexStatus != null,
                indexError,
                indexStatus == null ? null : indexStatus.documentCount(),
                indexStatus == null ? null : indexStatus.chunkCount(),
                indexStatus == null ? null : indexStatus.faissReady(),
                indexStatus == null ? null : indexStatus.bm25Ready(),
                indexStatus == null ? null : indexStatus.indexBuilt(),
                indexStatus == null ? null : indexStatus.embeddingLoaded(),
                report == null ? null : toDetail(report));
    }

    /**
     * 就绪状态映射：ready=false → NOT_READY；ready=true 且 degraded → DEGRADED；否则 READY。
     * 语义完全由 {@link ReadinessState} 决定，Python 状态不参与。
     */
    static String statusOf(ReadinessState readiness) {
        if (!readiness.isReady()) {
            return "NOT_READY";
        }
        return readiness.isDegraded() ? "DEGRADED" : "READY";
    }

    private static IndexStatusSnapshot.RecoveryDetail toDetail(StartupRecoveryService.RecoveryReport report) {
        return new IndexStatusSnapshot.RecoveryDetail(
                report.success(),
                report.readyDocuments(),
                report.chunkCount(),
                report.deletedDocuments(),
                report.deletingFailures().size(),
                report.deletingFailures(),
                report.convergedPendingDocuments(),
                report.pendingFailures().size(),
                report.pendingFailures(),
                report.indexOk(),
                report.rebuildError(),
                report.reason(),
                report.finishedAt());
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
}
