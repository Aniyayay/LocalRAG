package com.localrag;

import com.localrag.client.IndexStatus;
import com.localrag.client.InternalAiClient;
import com.localrag.client.RebuildIndexRequest;
import com.localrag.client.RebuildIndexResponse;
import com.localrag.client.exception.InternalAiConnectionException;
import com.localrag.model.DocumentRecord;
import com.localrag.model.DocumentStatus;
import com.localrag.repository.DocumentRepository;
import com.localrag.service.DocumentService;
import com.localrag.service.IndexRebuildAssembler;
import com.localrag.service.ReadinessState;
import com.localrag.service.StartupRecoveryService;
import com.localrag.service.exception.DocumentNotFoundException;
import com.localrag.service.exception.IndexRebuildDataException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.ConnectException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 启动恢复器的失败路径与幂等性单元测试（Mockito，不连接数据库与 Python）。
 *
 * <p>覆盖集成测试难以构造的分支：单条 DELETING 失败隔离、PENDING 状态更新失败、
 * Python 不可用、数据组装异常、计数不一致、重复触发只执行一次。</p>
 */
class StartupRecoveryUnitTest {

    private DocumentRepository documents;
    private DocumentService documentService;
    private IndexRebuildAssembler assembler;
    private InternalAiClient aiClient;
    private ReadinessState readiness;

    @BeforeEach
    void setUp() {
        documents = mock(DocumentRepository.class);
        documentService = mock(DocumentService.class);
        assembler = mock(IndexRebuildAssembler.class);
        aiClient = mock(InternalAiClient.class);
        readiness = new ReadinessState();
    }

    private StartupRecoveryService service() {
        return new StartupRecoveryService(documents, documentService, assembler, aiClient, readiness);
    }

    private static DocumentRecord document(String id, String status) {
        return new DocumentRecord(id, id + ".txt", "txt", 10, id + "/" + id + ".txt",
                status, "2026-12-08T00:00:00Z", "2026-12-08T00:00:00Z", null);
    }

    private static RebuildIndexResponse emptyResponse() {
        return new RebuildIndexResponse(0, 0, new IndexStatus(0, 0, false, false, true, true));
    }

    private void stubEmptyReadySet() {
        when(assembler.buildReadyRequest()).thenReturn(new RebuildIndexRequest(List.of()));
    }

    private void stubNoDeletingNoPending() {
        when(documents.findByStatus(DocumentStatus.DELETING)).thenReturn(List.of());
        when(documents.findByStatus(DocumentStatus.PENDING)).thenReturn(List.of());
    }

    // ---------- DELETING 隔离 ----------

    @Test
    void deletingFailureDoesNotStopOtherDocuments() {
        when(documents.findByStatus(DocumentStatus.DELETING)).thenReturn(
                List.of(document("d1", DocumentStatus.DELETING), document("d2", DocumentStatus.DELETING)));
        when(documents.findByStatus(DocumentStatus.PENDING)).thenReturn(List.of());
        doThrow(new IllegalStateException("模拟索引删除失败"))
                .when(documentService).delete("d1");
        stubEmptyReadySet();
        when(aiClient.rebuildIndex(any())).thenReturn(emptyResponse());

        StartupRecoveryService.RecoveryReport report = service().recover();

        verify(documentService).delete("d1");
        verify(documentService).delete("d2");
        assertEquals(1, report.deletingFailures().size());
        assertTrue(report.deletingFailures().get(0).startsWith("d1"));
        assertTrue(report.indexOk());
        assertEquals(1, report.deletedDocuments());
        assertTrue(report.ready());
        assertTrue(report.degraded());
        assertTrue(report.reason().contains("d1"));
    }

    @Test
    void alreadyDeletedDocumentIsTreatedAsSuccess() {
        when(documents.findByStatus(DocumentStatus.DELETING))
                .thenReturn(List.of(document("d1", DocumentStatus.DELETING)));
        when(documents.findByStatus(DocumentStatus.PENDING)).thenReturn(List.of());
        doThrow(new DocumentNotFoundException("文档不存在: d1"))
                .when(documentService).delete("d1");
        stubEmptyReadySet();
        when(aiClient.rebuildIndex(any())).thenReturn(emptyResponse());

        StartupRecoveryService.RecoveryReport report = service().recover();

        assertEquals(1, report.deletedDocuments());
        assertTrue(report.deletingFailures().isEmpty());
        assertTrue(report.ready());
        assertFalse(report.degraded());
    }

    // ---------- PENDING 收敛 ----------

    @Test
    void pendingUpdateFailureKeepsNotReady() {
        stubNoDeletingNoPending();
        when(documents.findByStatus(DocumentStatus.PENDING))
                .thenReturn(List.of(document("p1", DocumentStatus.PENDING)));
        when(documents.updateStatus(eq("p1"), eq(DocumentStatus.FAILED), anyString(), anyString()))
                .thenReturn(0);
        stubEmptyReadySet();
        when(aiClient.rebuildIndex(any())).thenReturn(emptyResponse());

        StartupRecoveryService.RecoveryReport report = service().recover();

        assertEquals(0, report.convergedPendingDocuments());
        assertEquals(1, report.pendingFailures().size());
        assertFalse(report.ready());
        assertTrue(report.reason().contains("PENDING"));
    }

    @Test
    void pendingDatabaseExceptionKeepsNotReady() {
        stubNoDeletingNoPending();
        when(documents.findByStatus(DocumentStatus.PENDING))
                .thenReturn(List.of(document("p1", DocumentStatus.PENDING)));
        when(documents.updateStatus(eq("p1"), eq(DocumentStatus.FAILED), anyString(), anyString()))
                .thenThrow(new IllegalStateException("模拟数据库写入失败"));
        stubEmptyReadySet();
        when(aiClient.rebuildIndex(any())).thenReturn(emptyResponse());

        StartupRecoveryService.RecoveryReport report = service().recover();

        assertEquals(1, report.pendingFailures().size());
        assertFalse(report.ready());
    }

    // ---------- 索引重建失败 ----------

    @Test
    void pythonUnavailableKeepsNotReady() {
        stubNoDeletingNoPending();
        stubEmptyReadySet();
        when(aiClient.rebuildIndex(any()))
                .thenThrow(new InternalAiConnectionException("连接失败", new ConnectException("refused")));

        StartupRecoveryService.RecoveryReport report = service().recover();

        assertFalse(report.indexOk());
        assertFalse(report.ready());
        assertTrue(report.rebuildError().contains("内部 AI 服务"));
        assertTrue(report.reason().contains("索引重建未成功"));
    }

    @Test
    void assemblerFailureKeepsNotReadyAndSkipsRebuild() {
        stubNoDeletingNoPending();
        when(assembler.buildReadyRequest()).thenThrow(new IndexRebuildDataException("embedding 长度为 100"));

        StartupRecoveryService.RecoveryReport report = service().recover();

        assertFalse(report.indexOk());
        assertFalse(report.ready());
        assertTrue(report.rebuildError().contains("数据组装失败"));
        verify(aiClient, never()).rebuildIndex(any());
    }

    @Test
    void countMismatchKeepsNotReady() {
        stubNoDeletingNoPending();
        when(assembler.buildReadyRequest()).thenReturn(new RebuildIndexRequest(List.of()));
        when(aiClient.rebuildIndex(any())).thenReturn(
                new RebuildIndexResponse(3, 9, new IndexStatus(3, 9, true, true, true, true)));

        StartupRecoveryService.RecoveryReport report = service().recover();

        assertFalse(report.indexOk());
        assertFalse(report.ready());
        assertTrue(report.rebuildError().contains("不一致"));
    }

    @Test
    void indexNotBuiltKeepsNotReady() {
        stubNoDeletingNoPending();
        stubEmptyReadySet();
        when(aiClient.rebuildIndex(any())).thenReturn(
                new RebuildIndexResponse(0, 0, new IndexStatus(0, 0, false, false, false, true)));

        StartupRecoveryService.RecoveryReport report = service().recover();

        assertFalse(report.indexOk());
        assertFalse(report.ready());
        assertTrue(report.rebuildError().contains("索引未标记为已构建"));
    }

    // ---------- 幂等 ----------

    @Test
    void duplicateRunTriggersSingleRebuild() {
        stubNoDeletingNoPending();
        stubEmptyReadySet();
        when(aiClient.rebuildIndex(any())).thenReturn(emptyResponse());
        StartupRecoveryService service = service();

        service.run(null);
        service.run(null);

        verify(aiClient, times(1)).rebuildIndex(any());
        assertTrue(readiness.isReady());
    }

    @Test
    void successfulRecoveryMarksReadyWithSummary() {
        stubNoDeletingNoPending();
        stubEmptyReadySet();
        when(aiClient.rebuildIndex(any())).thenReturn(emptyResponse());

        StartupRecoveryService.RecoveryReport report = service().recover();

        assertTrue(report.ready());
        assertFalse(report.degraded());
        assertEquals("启动恢复完成", report.reason());
        assertTrue(readiness.isReady());
        assertNull(report.rebuildError());
    }
}
