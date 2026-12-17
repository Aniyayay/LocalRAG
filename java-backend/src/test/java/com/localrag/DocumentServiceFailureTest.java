package com.localrag;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.localrag.client.DeleteIndexResponse;
import com.localrag.client.InternalAiClient;
import com.localrag.client.exception.InternalAiConnectionException;
import com.localrag.client.exception.InternalAiHttpException;
import com.localrag.config.DocumentStorageProperties;
import com.localrag.model.DocumentRecord;
import com.localrag.model.DocumentStatus;
import com.localrag.repository.ChunkRepository;
import com.localrag.repository.DocumentRepository;
import com.localrag.service.DocumentService;
import com.localrag.service.DocumentService.DeleteResult;
import com.localrag.service.DocumentService.UploadResult;
import com.localrag.service.IndexSyncState;
import com.localrag.service.exception.DocumentProcessingException;
import com.localrag.storage.DocumentStorage;
import com.localrag.support.PythonFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataAccessException;
import org.springframework.mock.web.MockMultipartFile;

import java.io.IOException;
import java.net.ConnectException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DocumentService 失败编排的单元测试（Mock 仓库/Python 客户端，真实临文件目录）。
 */
class DocumentServiceFailureTest {

    @TempDir
    Path tempDir;

    private DocumentRepository documents;
    private ChunkRepository chunks;
    private InternalAiClient client;
    private DocumentStorage storage;
    private DocumentStorageProperties properties;
    private DocumentService service;

    @BeforeEach
    void setUp() {
        documents = mock(DocumentRepository.class);
        chunks = mock(ChunkRepository.class);
        client = mock(InternalAiClient.class);
        properties = new DocumentStorageProperties(tempDir.toString(), 50L * 1024 * 1024, 2000);
        storage = new DocumentStorage(properties);
        service = new DocumentService(documents, chunks, storage, client,
                new ObjectMapper(), properties, new IndexSyncState());
    }

    private static MockMultipartFile file(String name, String content) {
        return new MockMultipartFile("file", name, "text/plain",
                content.getBytes(StandardCharsets.UTF_8));
    }

    private static DocumentRecord readyDocument(String id, String filePath) {
        return new DocumentRecord(id, "a.txt", "txt", 10L, filePath,
                DocumentStatus.READY, "t0", "t0", null);
    }

    @Test
    void pendingInsertFailureCleansSavedFile() throws IOException {
        doThrow(new DataAccessException("db failure") {
        }).when(documents).insert(any());

        assertThrows(DataAccessException.class, () -> service.upload(file("a.txt", "hello")));

        try (var walk = Files.walk(tempDir)) {
            assertTrue(walk.filter(Files::isRegularFile).findAny().isEmpty(), "保存的文件应被清理");
        }
    }

    @Test
    void emptyChunksMarkFailedAndThrow() {
        when(client.processDocument(any(), anyString()))
                .thenAnswer(invocation -> PythonFixtures.processedDocument(invocation.getArgument(1), 0));

        assertThrows(DocumentProcessingException.class, () -> service.upload(file("a.txt", "hello")));
        verify(documents).updateStatus(anyString(), eq(DocumentStatus.FAILED), any(), anyString());
    }

    @Test
    void chunkTransactionFailureMarksFailedAndThrows() {
        when(client.processDocument(any(), anyString()))
                .thenAnswer(invocation -> PythonFixtures.processedDocument(invocation.getArgument(1), 1));
        doThrow(new DataAccessException("db failure") {
        }).when(documents).saveChunksAndMarkReady(anyString(), anyList(), anyString());

        assertThrows(DataAccessException.class, () -> service.upload(file("a.txt", "hello")));
        verify(documents).updateStatus(anyString(), eq(DocumentStatus.FAILED), any(), anyString());
    }

    @Test
    void indexSyncFailureKeepsReadyAndReportsWarning() {
        when(client.processDocument(any(), anyString()))
                .thenAnswer(invocation -> PythonFixtures.processedDocument(invocation.getArgument(1), 1));
        when(client.indexDocument(anyString(), anyList()))
                .thenThrow(new InternalAiHttpException(500, "down", new RuntimeException("boom")));

        UploadResult result = service.upload(file("a.txt", "hello"));

        assertEquals(DocumentStatus.READY, result.status());
        assertFalse(result.indexSynced());
        assertNotNull(result.indexWarning());
        verify(documents, never()).updateStatus(anyString(), eq(DocumentStatus.FAILED), any(), any());
    }

    @Test
    void deleteIndexFailureKeepsDeletingState() {
        when(documents.findById("doc-1")).thenReturn(Optional.of(readyDocument("doc-1", "doc-1/a.txt")));
        when(client.deleteIndexDocument("doc-1"))
                .thenThrow(new InternalAiConnectionException("down", new ConnectException("refused")));

        assertThrows(InternalAiConnectionException.class, () -> service.delete("doc-1"));
        verify(documents).markDeleting(eq("doc-1"), anyString());
        verify(documents, never()).deleteById(any());
    }

    @Test
    void deleteDatabaseFailureKeepsDeletingStateAndFile() {
        DocumentStorage.StoredFile stored = storage.save("a.txt",
                "hello".getBytes(StandardCharsets.UTF_8), "doc-1");
        when(documents.findById("doc-1"))
                .thenReturn(Optional.of(readyDocument("doc-1", stored.relativePath())));
        when(client.deleteIndexDocument("doc-1")).thenReturn(new DeleteIndexResponse(true));
        doThrow(new DataAccessException("db failure") {
        }).when(documents).deleteById("doc-1");

        assertThrows(DataAccessException.class, () -> service.delete("doc-1"));
        assertTrue(storage.existsByRelativePath(stored.relativePath()));
        verify(documents).markDeleting(eq("doc-1"), anyString());
    }

    @Test
    void deleteFileFailureIsReported() {
        DocumentStorage mockedStorage = mock(DocumentStorage.class);
        DocumentService mockedService = new DocumentService(documents, chunks, mockedStorage, client,
                new ObjectMapper(), properties, new IndexSyncState());
        when(documents.findById("doc-1")).thenReturn(Optional.of(readyDocument("doc-1", "doc-1/a.txt")));
        when(client.deleteIndexDocument("doc-1")).thenReturn(new DeleteIndexResponse(true));
        when(mockedStorage.delete("doc-1/a.txt")).thenReturn(false);

        DeleteResult result = mockedService.delete("doc-1");

        assertTrue(result.deleted());
        assertFalse(result.fileDeleted());
        assertTrue(result.message().contains("清理失败"));
    }
}
