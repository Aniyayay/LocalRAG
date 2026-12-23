package com.localrag;

import com.localrag.client.IndexStatus;
import com.localrag.client.InternalAiClient;
import com.localrag.client.exception.InternalAiConnectionException;
import com.localrag.service.IndexStatusService;
import com.localrag.service.IndexStatusSnapshot;
import com.localrag.service.ReadinessState;
import com.localrag.service.StartupRecoveryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.ConnectException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 索引状态快照组装的单元测试（Mockito，不连接数据库与 Python）。
 *
 * <p>覆盖：三种对外状态映射、Python 失败隔离（不影响就绪状态）、恢复明细映射、
 * 无恢复记录时的 null 语义。</p>
 */
class IndexStatusServiceTest {

    private ReadinessState readiness;
    private StartupRecoveryService recoveryService;
    private InternalAiClient aiClient;
    private IndexStatusService service;

    @BeforeEach
    void setUp() {
        readiness = new ReadinessState();
        recoveryService = mock(StartupRecoveryService.class);
        aiClient = mock(InternalAiClient.class);
        service = new IndexStatusService(readiness, recoveryService, aiClient);
    }

    private static StartupRecoveryService.RecoveryReport report(boolean success, boolean ready,
                                                               boolean degraded, String reason,
                                                               List<String> deletingFailures,
                                                               List<String> pendingFailures,
                                                               String rebuildError) {
        return new StartupRecoveryService.RecoveryReport(
                1, 2, 3, 6, rebuildError == null,
                deletingFailures, pendingFailures, rebuildError,
                ready, degraded, reason, success, "2026-12-08T13:00:00Z");
    }

    private static IndexStatus status(int documents, int chunks) {
        boolean ready = chunks > 0;
        return new IndexStatus(documents, chunks, ready, ready, true, true);
    }

    // ---------- 状态映射 ----------

    @Test
    void notReadyMapsToNotReady() {
        readiness.markNotReady("启动恢复失败：索引重建未成功（测试）");
        when(aiClient.indexStatus()).thenReturn(status(0, 0));
        when(recoveryService.currentPhase()).thenReturn(StartupRecoveryService.RecoveryPhase.FAILED);

        IndexStatusSnapshot snapshot = service.snapshot();

        assertEquals("NOT_READY", snapshot.status());
        assertFalse(snapshot.ready());
        assertFalse(snapshot.degraded());
        assertTrue(snapshot.reason().contains("索引重建未成功"));
        assertEquals("FAILED", snapshot.recoveryPhase());
    }

    @Test
    void readyMapsToReady() {
        readiness.markReady();
        when(aiClient.indexStatus()).thenReturn(status(2, 5));
        when(recoveryService.currentPhase()).thenReturn(StartupRecoveryService.RecoveryPhase.COMPLETED);

        IndexStatusSnapshot snapshot = service.snapshot();

        assertEquals("READY", snapshot.status());
        assertTrue(snapshot.ready());
        assertFalse(snapshot.degraded());
    }

    @Test
    void degradedMapsToDegraded() {
        readiness.markDegraded("启动恢复完成，但存在 1 个 DELETING 文档续删失败");
        when(aiClient.indexStatus()).thenReturn(status(2, 5));
        when(recoveryService.currentPhase()).thenReturn(StartupRecoveryService.RecoveryPhase.COMPLETED);

        IndexStatusSnapshot snapshot = service.snapshot();

        assertEquals("DEGRADED", snapshot.status());
        assertTrue(snapshot.ready());
        assertTrue(snapshot.degraded());
        assertTrue(snapshot.reason().contains("DELETING"));
    }

    // ---------- 索引统计 ----------

    @Test
    void indexStatisticsComeFromPython() {
        readiness.markReady();
        when(aiClient.indexStatus()).thenReturn(status(7, 42));
        when(recoveryService.currentPhase()).thenReturn(StartupRecoveryService.RecoveryPhase.COMPLETED);

        IndexStatusSnapshot snapshot = service.snapshot();

        assertTrue(snapshot.indexAvailable());
        assertNull(snapshot.indexError());
        assertEquals(7, snapshot.documentCount());
        assertEquals(42, snapshot.chunkCount());
        assertEquals(Boolean.TRUE, snapshot.faissReady());
        assertEquals(Boolean.TRUE, snapshot.bm25Ready());
        assertEquals(Boolean.TRUE, snapshot.indexBuilt());
        assertEquals(Boolean.TRUE, snapshot.embeddingLoaded());
    }

    // ---------- Python 失败隔离 ----------

    @Test
    void pythonFailureYieldsUnavailableWithoutFakingZeroes() {
        readiness.markReady();
        when(aiClient.indexStatus())
                .thenThrow(new InternalAiConnectionException("连接失败", new ConnectException("refused")));
        when(recoveryService.currentPhase()).thenReturn(StartupRecoveryService.RecoveryPhase.COMPLETED);

        IndexStatusSnapshot snapshot = service.snapshot();

        assertFalse(snapshot.indexAvailable());
        assertTrue(snapshot.indexError().contains("连接失败"));
        assertNull(snapshot.documentCount());
        assertNull(snapshot.chunkCount());
        assertNull(snapshot.faissReady());
        assertNull(snapshot.bm25Ready());
        assertNull(snapshot.indexBuilt());
        assertNull(snapshot.embeddingLoaded());
        // Java 就绪状态不受 Python 查询失败影响
        assertTrue(readiness.isReady());
        assertEquals("READY", snapshot.status());
    }

    @Test
    void pythonFailureDoesNotMutateReadinessState() {
        readiness.markNotReady("原始原因");
        String before = readiness.reason();
        String beforeAt = readiness.updatedAt();
        when(aiClient.indexStatus()).thenThrow(new IllegalStateException("boom"));
        when(recoveryService.currentPhase()).thenReturn(StartupRecoveryService.RecoveryPhase.FAILED);

        IndexStatusSnapshot snapshot = service.snapshot();

        assertEquals("NOT_READY", snapshot.status());
        assertEquals(before, readiness.reason());
        assertEquals(beforeAt, readiness.updatedAt());
        verify(recoveryService, never()).recover();
    }

    // ---------- 恢复明细 ----------

    @Test
    void recoveryDetailIsMappedFromLastReport() {
        readiness.markDegraded("启动恢复完成，但存在 1 个 DELETING 文档续删失败");
        when(aiClient.indexStatus()).thenReturn(status(3, 6));
        StartupRecoveryService.RecoveryReport lastReport = report(false, true, true,
                "启动恢复完成，但存在 1 个 DELETING 文档续删失败",
                List.of("doc-x: HTTP 500"), List.of(), null);
        when(recoveryService.lastReport()).thenReturn(lastReport);
        when(recoveryService.currentPhase()).thenReturn(StartupRecoveryService.RecoveryPhase.COMPLETED);

        IndexStatusSnapshot snapshot = service.snapshot();

        assertFalse(snapshot.lastRecoverySuccess());
        assertEquals("2026-12-08T13:00:00Z", snapshot.lastRecoveryAt());
        IndexStatusSnapshot.RecoveryDetail detail = snapshot.lastRecovery();
        assertEquals(false, detail.success());
        assertEquals(3, detail.readyDocuments());
        assertEquals(6, detail.readyChunks());
        assertEquals(1, detail.deletingSucceeded());
        assertEquals(1, detail.deletingFailed());
        assertEquals(List.of("doc-x: HTTP 500"), detail.deletingFailures());
        assertEquals(2, detail.pendingSucceeded());
        assertEquals(0, detail.pendingFailed());
        assertTrue(detail.indexRebuilt());
        assertNull(detail.rebuildError());
        assertEquals("2026-12-08T13:00:00Z", detail.finishedAt());
    }

    @Test
    void pendingFailureIsVisibleInDetail() {
        readiness.markNotReady("启动恢复失败：PENDING 文档收敛失败（p1: 状态更新影响行数为 0）");
        when(aiClient.indexStatus()).thenReturn(status(0, 0));
        when(recoveryService.lastReport()).thenReturn(report(false, false, false,
                "启动恢复失败：PENDING 文档收敛失败（p1: 状态更新影响行数为 0）",
                List.of(), List.of("p1: 状态更新影响行数为 0"), null));
        when(recoveryService.currentPhase()).thenReturn(StartupRecoveryService.RecoveryPhase.FAILED);

        IndexStatusSnapshot snapshot = service.snapshot();

        assertEquals("NOT_READY", snapshot.status());
        assertEquals(false, snapshot.lastRecovery().success());
        assertEquals(1, snapshot.lastRecovery().pendingFailed());
        assertEquals(List.of("p1: 状态更新影响行数为 0"), snapshot.lastRecovery().pendingFailures());
    }

    @Test
    void rebuildFailureReasonIsVisible() {
        readiness.markNotReady("启动恢复失败：索引重建未成功（调用内部 AI 服务失败: HTTP 500）");
        when(aiClient.indexStatus()).thenReturn(status(0, 0));
        when(recoveryService.lastReport()).thenReturn(report(false, false, false,
                "启动恢复失败：索引重建未成功（调用内部 AI 服务失败: HTTP 500）",
                List.of(), List.of(), "调用内部 AI 服务失败: HTTP 500"));
        when(recoveryService.currentPhase()).thenReturn(StartupRecoveryService.RecoveryPhase.FAILED);

        IndexStatusSnapshot snapshot = service.snapshot();

        assertEquals("NOT_READY", snapshot.status());
        assertEquals(false, snapshot.lastRecovery().indexRebuilt());
        assertEquals("调用内部 AI 服务失败: HTTP 500", snapshot.lastRecovery().rebuildError());
    }

    @Test
    void noRecoveryReportYieldsNullRecoveryFields() {
        readiness.markNotReady("启动恢复未完成");
        when(aiClient.indexStatus()).thenReturn(status(0, 0));
        when(recoveryService.lastReport()).thenReturn(null);
        when(recoveryService.currentPhase()).thenReturn(StartupRecoveryService.RecoveryPhase.NOT_STARTED);

        IndexStatusSnapshot snapshot = service.snapshot();

        assertEquals("NOT_STARTED", snapshot.recoveryPhase());
        assertNull(snapshot.lastRecoverySuccess());
        assertNull(snapshot.lastRecoveryAt());
        assertNull(snapshot.lastRecovery());
    }

    @Test
    void snapshotDoesNotTriggerRecovery() {
        readiness.markReady();
        when(aiClient.indexStatus()).thenReturn(status(1, 1));
        when(recoveryService.currentPhase()).thenReturn(StartupRecoveryService.RecoveryPhase.COMPLETED);

        service.snapshot();

        verify(recoveryService, never()).recover();
        verify(aiClient).indexStatus();
        assertSame(StartupRecoveryService.RecoveryPhase.COMPLETED, recoveryService.currentPhase());
    }
}
