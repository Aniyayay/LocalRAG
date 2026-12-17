package com.localrag.service;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * 索引与恢复状态的对外快照（{@code GET /api/index/status} 的响应体）。
 *
 * <p>设计要点：
 * <ul>
 *   <li>业务状态以 Java {@link ReadinessState} 为准，不由 Python 的 {@code index_built} 推断；</li>
 *   <li>索引统计来自 Python 的真实状态查询（{@code GET /internal/index/status}）；
 *       Python 不可用时置 {@code indexAvailable=false}、统计字段为 null，绝不返回伪造的 0；</li>
 *   <li>恢复信息来自最近一次 {@link StartupRecoveryService} 执行结果（进程内保留）。</li>
 * </ul>
 *
 * @param status             READY / DEGRADED / NOT_READY（由 ready 与 degraded 映射而来）
 * @param ready              业务是否就绪（ReadinessState.ready）
 * @param degraded           是否存在已记录的非阻断问题（ReadinessState.degraded）
 * @param reason             当前未就绪或降级原因（ReadinessState.reason）
 * @param updatedAt          就绪状态最后更新时间（ISO-8601）
 * @param recoveryPhase      当前或最近一次恢复阶段（NOT_STARTED / RECOVERING_* / VERIFYING / COMPLETED / FAILED）
 * @param lastRecoverySuccess 最近一次恢复是否所有步骤均成功；未执行过恢复时为 null
 * @param lastRecoveryAt     最近一次恢复完成时间（ISO-8601）；未执行过恢复时为 null
 * @param indexAvailable     Python 索引状态是否可用（false 时统计字段为 null）
 * @param indexError         Python 索引状态不可用的原因（可用时为 null）
 * @param documentCount      Python 索引中的文档数（不可用时为 null）
 * @param chunkCount         Python 索引中的 Chunk 数（不可用时为 null）
 * @param faissReady         FAISS 是否可用（不可用时为 null）
 * @param bm25Ready          BM25 是否可用（不可用时为 null）
 * @param indexBuilt         索引是否已构建（不可用时为 null）
 * @param embeddingLoaded    Embedding 模型是否已加载（不可用时为 null）
 * @param lastRecovery       最近一次恢复的明细；未执行过恢复时为 null
 */
public record IndexStatusSnapshot(
        @JsonProperty("status") String status,
        @JsonProperty("ready") boolean ready,
        @JsonProperty("degraded") boolean degraded,
        @JsonProperty("reason") String reason,
        @JsonProperty("updated_at") String updatedAt,
        @JsonProperty("recovery_phase") String recoveryPhase,
        @JsonProperty("last_recovery_success") Boolean lastRecoverySuccess,
        @JsonProperty("last_recovery_at") String lastRecoveryAt,
        @JsonProperty("index_available") boolean indexAvailable,
        @JsonProperty("index_error") String indexError,
        @JsonProperty("document_count") Integer documentCount,
        @JsonProperty("chunk_count") Integer chunkCount,
        @JsonProperty("faiss_ready") Boolean faissReady,
        @JsonProperty("bm25_ready") Boolean bm25Ready,
        @JsonProperty("index_built") Boolean indexBuilt,
        @JsonProperty("embedding_loaded") Boolean embeddingLoaded,
        @JsonProperty("last_recovery") RecoveryDetail lastRecovery
) {

    /**
     * 最近一次启动恢复的明细。
     *
     * @param success          是否所有步骤均成功（含 DELETING 清理）
     * @param readyDocuments   纳入重建的 READY 文档数
     * @param readyChunks      纳入重建的 Chunk 数
     * @param deletingSucceeded 续删成功的 DELETING 文档数
     * @param deletingFailed   续删失败的 DELETING 文档数
     * @param deletingFailures 续删失败原因清单
     * @param pendingSucceeded 收敛为 FAILED 的 PENDING 文档数
     * @param pendingFailed    收敛失败的 PENDING 文档数
     * @param pendingFailures  收敛失败原因清单
     * @param indexRebuilt     索引重建是否成功且计数一致
     * @param rebuildError     索引重建失败原因（成功时为 null）
     * @param reason           恢复结束时的状态说明
     * @param finishedAt       恢复完成时间（ISO-8601）
     */
    public record RecoveryDetail(
            @JsonProperty("success") boolean success,
            @JsonProperty("ready_documents") int readyDocuments,
            @JsonProperty("ready_chunks") int readyChunks,
            @JsonProperty("deleting_succeeded") int deletingSucceeded,
            @JsonProperty("deleting_failed") int deletingFailed,
            @JsonProperty("deleting_failures") List<String> deletingFailures,
            @JsonProperty("pending_succeeded") int pendingSucceeded,
            @JsonProperty("pending_failed") int pendingFailed,
            @JsonProperty("pending_failures") List<String> pendingFailures,
            @JsonProperty("index_rebuilt") boolean indexRebuilt,
            @JsonProperty("rebuild_error") String rebuildError,
            @JsonProperty("reason") String reason,
            @JsonProperty("finished_at") String finishedAt
    ) {
    }
}
