package com.localrag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.localrag.client.InternalAiClient;
import com.localrag.client.RebuildChunk;
import com.localrag.client.RebuildDocument;
import com.localrag.client.RebuildIndexRequest;
import com.localrag.client.RebuildIndexResponse;
import com.localrag.client.exception.InternalAiHttpException;
import com.localrag.model.ChunkRecord;
import com.localrag.model.DocumentRecord;
import com.localrag.model.DocumentStatus;
import com.localrag.repository.ChunkRepository;
import com.localrag.repository.DocumentRepository;
import com.localrag.service.IndexRebuildAssembler;
import com.localrag.service.exception.IndexRebuildDataException;
import com.localrag.support.MockPythonServer;
import com.localrag.support.PythonFixtures;
import com.localrag.util.EmbeddingCodec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 索引重建请求组装测试（真实 SQLite + Mock Python 服务）。
 *
 * <p>覆盖：READY 筛选、多文档多 Chunk 组装与排序、embedding 无损 Base64 转换、
 * 空 READY 集合、各类非法数据的显式失败，以及与 Python 契约逐字段一致的
 * 端到端请求校验。</p>
 */
@SpringBootTest
class IndexRebuildAssemblerTest {

    private static final MockPythonServer PYTHON;
    private static final Path DB_PATH;
    private static final Path STORAGE_PATH;

    static {
        try {
            PYTHON = new MockPythonServer();
            STORAGE_PATH = Files.createDirectories(
                    Path.of(".tmp", "test-docs", UUID.randomUUID().toString()));
            DB_PATH = Files.createDirectories(
                    Path.of(".tmp", "test-db-3c5", UUID.randomUUID().toString())).resolve("localrag.db");
        } catch (IOException e) {
            throw new IllegalStateException("初始化测试环境失败", e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("localrag.database.path", () -> DB_PATH.toString());
        registry.add("localrag.documents.storage-path", () -> STORAGE_PATH.toString());
        registry.add("localrag.internal-ai.base-url", () -> PYTHON.baseUrl());
    }

    @AfterAll
    static void shutdown() {
        PYTHON.close();
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private DocumentRepository documentRepository;
    @Autowired
    private ChunkRepository chunkRepository;
    @Autowired
    private IndexRebuildAssembler assembler;
    @Autowired
    private InternalAiClient internalAiClient;

    private static final AtomicInteger SEQUENCE = new AtomicInteger();

    @BeforeEach
    void cleanDatabase() {
        PYTHON.reset();
        jdbcTemplate.update("DELETE FROM documents");
    }

    // ---------- 数据准备 ----------

    private String insertDocument(String id, String status) {
        int order = SEQUENCE.incrementAndGet();
        jdbcTemplate.update(
                "INSERT INTO documents (id, file_name, file_type, file_size, file_path, status, "
                        + "created_at, updated_at, error_message) VALUES (?, ?, 'txt', 10, ?, ?, ?, ?, NULL)",
                id,
                id + ".txt",
                id + "/" + id + ".txt",
                status,
                String.format("2026-12-07T00:00:%02dZ", order % 60),
                String.format("2026-12-07T00:00:%02dZ", order % 60));
        return id;
    }

    private void insertChunk(String documentId, int chunkIndex, byte[] embedding) {
        insertChunk(documentId, chunkIndex, embedding, "{}");
    }

    private void insertChunk(String documentId, int chunkIndex, byte[] embedding, String metadataJson) {
        String chunkId = documentId + ":" + String.format("%05d", chunkIndex);
        jdbcTemplate.update(
                "INSERT INTO chunks (id, document_id, chunk_index, content, source_file, source_type, "
                        + "page_number, start_offset, end_offset, metadata, embedding, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                chunkId,
                documentId,
                chunkIndex,
                "第" + chunkIndex + "块文本",
                documentId + ".txt",
                "txt",
                1,
                chunkIndex * 10,
                chunkIndex * 10 + 5,
                metadataJson,
                embedding,
                "2026-12-07T00:00:00Z");
    }

    private void insertReadyDocumentWithChunks(String documentId, int chunkCount) {
        insertDocument(documentId, DocumentStatus.READY);
        for (int i = 0; i < chunkCount; i++) {
            insertChunk(documentId, i, PythonFixtures.embeddingBytes());
        }
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        Iterator<String> iterator = node.fieldNames();
        iterator.forEachRemaining(names::add);
        names.sort(String::compareTo);
        return names;
    }

    // ---------- READY 筛选 ----------

    @Test
    void onlyReadyDocumentsAreAssembled() {
        insertReadyDocumentWithChunks("ready-doc", 2);
        insertDocument("failed-doc", DocumentStatus.FAILED);
        insertChunk("failed-doc", 0, PythonFixtures.embeddingBytes());
        insertDocument("deleting-doc", DocumentStatus.DELETING);
        insertChunk("deleting-doc", 0, PythonFixtures.embeddingBytes());
        insertDocument("pending-doc", DocumentStatus.PENDING);
        insertChunk("pending-doc", 0, PythonFixtures.embeddingBytes());
        insertDocument("active-doc", DocumentStatus.ACTIVE);
        insertChunk("active-doc", 0, PythonFixtures.embeddingBytes());

        RebuildIndexRequest request = assembler.buildReadyRequest();

        assertEquals(1, request.documents().size());
        assertEquals("ready-doc", request.documents().get(0).documentId());
        assertEquals(2, request.documents().get(0).chunks().size());
    }

    @Test
    void emptyReadySetProducesEmptyDocumentList() {
        insertDocument("failed-doc", DocumentStatus.FAILED);
        insertChunk("failed-doc", 0, PythonFixtures.embeddingBytes());
        insertDocument("deleting-doc", DocumentStatus.DELETING);

        RebuildIndexRequest request = assembler.buildReadyRequest();

        assertTrue(request.documents().isEmpty());
    }

    @Test
    void readyDocumentWithoutChunksIsStillRepresented() {
        insertDocument("empty-ready", DocumentStatus.READY);

        RebuildIndexRequest request = assembler.buildReadyRequest();

        assertEquals(1, request.documents().size());
        assertEquals("empty-ready", request.documents().get(0).documentId());
        assertTrue(request.documents().get(0).chunks().isEmpty());
    }

    // ---------- 多文档 / 多 Chunk ----------

    @Test
    void multipleDocumentsAndChunksAreAssembledWithOrdering() {
        insertDocument("doc-1", DocumentStatus.READY);
        insertDocument("doc-2", DocumentStatus.READY);
        insertChunk("doc-1", 2, PythonFixtures.embeddingBytes());
        insertChunk("doc-1", 0, PythonFixtures.embeddingBytes());
        insertChunk("doc-1", 1, PythonFixtures.embeddingBytes());
        insertChunk("doc-2", 0, PythonFixtures.embeddingBytes());
        insertChunk("doc-2", 1, PythonFixtures.embeddingBytes());

        RebuildIndexRequest request = assembler.buildReadyRequest();

        assertEquals(2, request.documents().size());
        List<String> documentIds = request.documents().stream().map(RebuildDocument::documentId).toList();
        assertTrue(documentIds.containsAll(List.of("doc-1", "doc-2")));
        for (RebuildDocument document : request.documents()) {
            List<Integer> indexes = document.chunks().stream().map(RebuildChunk::chunkIndex).toList();
            List<Integer> expected = new ArrayList<>();
            for (int i = 0; i < indexes.size(); i++) {
                expected.add(i);
            }
            assertEquals(expected, indexes, "Chunk 必须按 chunk_index 升序");
            for (RebuildChunk chunk : document.chunks()) {
                assertTrue(chunk.chunkId().startsWith(document.documentId() + ":"));
                assertTrue(chunk.text().startsWith("第"));
            }
        }
        assertEquals(3, request.documents().stream()
                .filter(d -> d.documentId().equals("doc-1")).findFirst().orElseThrow()
                .chunks().size());
    }

    // ---------- embedding 转换 ----------

    @Test
    void embeddingBlobIsLosslesslyEncodedToBase64() {
        byte[] blob = PythonFixtures.embeddingBytes();
        insertDocument("doc-emb", DocumentStatus.READY);
        insertChunk("doc-emb", 0, blob, "{\"page\":1}");

        RebuildIndexRequest request = assembler.buildReadyRequest();

        RebuildChunk chunk = request.documents().get(0).chunks().get(0);
        byte[] decoded = Base64.getDecoder().decode(chunk.embeddingBase64());
        assertEquals(EmbeddingCodec.BYTE_LENGTH, decoded.length);
        assertArrayEquals(blob, decoded, "Base64 往返后字节必须完全一致");
        assertArrayEquals(EmbeddingCodec.decode(blob), EmbeddingCodec.decode(decoded),
                "解码出的 512 维 float 向量必须一致");
        assertEquals("第0块文本", chunk.text());
        assertEquals(Map.of("page", 1), chunk.metadata());
        assertEquals("doc-emb.txt", chunk.sourceFile());
        assertEquals("txt", chunk.sourceType());
        assertEquals(1, chunk.pageNumber());
        assertEquals(0, chunk.startOffset());
        assertEquals(5, chunk.endOffset());
    }

    @Test
    void nullMetadataBecomesEmptyMap() {
        insertDocument("doc-meta", DocumentStatus.READY);
        insertChunk("doc-meta", 0, PythonFixtures.embeddingBytes(), null);

        RebuildIndexRequest request = assembler.buildReadyRequest();

        assertEquals(Map.of(), request.documents().get(0).chunks().get(0).metadata());
    }

    // ---------- 非法数据显式失败 ----------

    @Test
    void wrongEmbeddingLengthFails() {
        insertDocument("doc-bad-emb", DocumentStatus.READY);
        insertChunk("doc-bad-emb", 0, new byte[100]);

        IndexRebuildDataException exception = assertThrows(IndexRebuildDataException.class,
                () -> assembler.buildReadyRequest());

        assertTrue(exception.getMessage().contains("doc-bad-emb:00000"));
        assertTrue(exception.getMessage().contains("2048"));
    }

    @Test
    void nullEmbeddingFails() {
        insertDocument("doc-null-emb", DocumentStatus.READY);
        insertChunk("doc-null-emb", 0, null);

        IndexRebuildDataException exception = assertThrows(IndexRebuildDataException.class,
                () -> assembler.buildReadyRequest());

        assertTrue(exception.getMessage().contains("embedding 为 null"));
    }

    @Test
    void nonFiniteEmbeddingFails() {
        byte[] blob = PythonFixtures.embeddingBytes();
        // 小端 float32 NaN 的字节序为 00 00 C0 7F
        blob[0] = (byte) 0x00;
        blob[1] = (byte) 0x00;
        blob[2] = (byte) 0xC0;
        blob[3] = (byte) 0x7F;
        insertDocument("doc-nan-emb", DocumentStatus.READY);
        insertChunk("doc-nan-emb", 0, blob);

        assertThrows(IndexRebuildDataException.class, () -> assembler.buildReadyRequest());
    }

    @Test
    void metadataWithInvalidJsonFails() {
        insertDocument("doc-bad-meta", DocumentStatus.READY);
        insertChunk("doc-bad-meta", 0, PythonFixtures.embeddingBytes(), "not-json");

        IndexRebuildDataException exception = assertThrows(IndexRebuildDataException.class,
                () -> assembler.buildReadyRequest());

        assertTrue(exception.getMessage().contains("metadata"));
    }

    @Test
    void chunkIdPrefixMismatchFails() {
        insertDocument("doc-prefix", DocumentStatus.READY);
        jdbcTemplate.update(
                "INSERT INTO chunks (id, document_id, chunk_index, content, source_file, source_type, "
                        + "page_number, start_offset, end_offset, metadata, embedding, created_at) "
                        + "VALUES ('other:00000', 'doc-prefix', 0, 'x', 'x.txt', 'txt', 1, 0, 1, '{}', ?, "
                        + "'2026-12-07T00:00:00Z')",
                PythonFixtures.embeddingBytes());

        IndexRebuildDataException exception = assertThrows(IndexRebuildDataException.class,
                () -> assembler.buildReadyRequest());

        assertTrue(exception.getMessage().contains("前缀不一致"));
    }

    @Test
    void duplicateChunkIdInAssemblyFails() {
        DocumentRecord document = new DocumentRecord("doc-dup", "doc-dup.txt", "txt", 10,
                "doc-dup/doc-dup.txt", DocumentStatus.READY,
                "2026-12-07T00:00:01Z", "2026-12-07T00:00:01Z", null);
        ChunkRecord chunk = new ChunkRecord("doc-dup:00000", "doc-dup", 0, "x", "doc-dup.txt", "txt",
                1, 0, 1, "{}", PythonFixtures.embeddingBytes(), "2026-12-07T00:00:01Z");

        IndexRebuildDataException exception = assertThrows(IndexRebuildDataException.class,
                () -> assembler.assemble(List.of(document), List.of(chunk, chunk)));

        assertTrue(exception.getMessage().contains("chunk_id 重复"));
    }

    @Test
    void nonReadyDocumentPassedToAssembleFails() {
        DocumentRecord deleting = new DocumentRecord("doc-del", "doc-del.txt", "txt", 10,
                "doc-del/doc-del.txt", DocumentStatus.DELETING,
                "2026-12-07T00:00:01Z", "2026-12-07T00:00:02Z", null);

        assertThrows(IndexRebuildDataException.class,
                () -> assembler.assemble(List.of(deleting), List.of()));
    }

    @Test
    void chunkOfForeignDocumentFails() {
        DocumentRecord document = new DocumentRecord("doc-a", "a.txt", "txt", 10, "doc-a/a.txt",
                DocumentStatus.READY, "2026-12-07T00:00:01Z", "2026-12-07T00:00:01Z", null);
        ChunkRecord foreign = new ChunkRecord("doc-b:00000", "doc-b", 0, "x", "b.txt", "txt",
                1, 0, 1, "{}", PythonFixtures.embeddingBytes(), "2026-12-07T00:00:01Z");

        IndexRebuildDataException exception = assertThrows(IndexRebuildDataException.class,
                () -> assembler.assemble(List.of(document), List.of(foreign)));

        assertTrue(exception.getMessage().contains("非 READY 文档"));
    }

    // ---------- 端到端契约 ----------

    @Test
    void endToEndRequestMatchesPythonContractAndParsesResponse() throws IOException {
        insertDocument("doc-e2e-1", DocumentStatus.READY);
        insertDocument("doc-e2e-2", DocumentStatus.READY);
        insertChunk("doc-e2e-1", 0, PythonFixtures.embeddingBytes());
        insertChunk("doc-e2e-1", 1, PythonFixtures.embeddingBytes());
        insertChunk("doc-e2e-2", 0, PythonFixtures.embeddingBytes());
        insertDocument("doc-e2e-failed", DocumentStatus.FAILED);
        insertChunk("doc-e2e-failed", 0, PythonFixtures.embeddingBytes());
        PYTHON.rebuildBody = PythonFixtures.rebuildResponseJson(2, 3);

        RebuildIndexRequest request = assembler.buildReadyRequest();
        RebuildIndexResponse response = internalAiClient.rebuildIndex(request);

        JsonNode root = new ObjectMapper().readTree(PYTHON.lastRebuildJson);
        assertEquals(List.of("documents"), fieldNames(root));
        assertEquals(2, root.get("documents").size());
        for (JsonNode document : root.get("documents")) {
            assertEquals(List.of("chunks", "document_id"), fieldNames(document));
            for (JsonNode chunk : document.get("chunks")) {
                assertEquals(List.of("chunk_id", "chunk_index", "embedding_base64", "end_offset",
                        "metadata", "page_number", "source_file", "source_type", "start_offset", "text"),
                        fieldNames(chunk));
            }
        }
        assertEquals(2, response.documentCount());
        assertEquals(3, response.chunkCount());
    }

    @Test
    void pythonRejectionIsSurfacedAsHttpException() {
        insertReadyDocumentWithChunks("doc-reject", 1);
        PYTHON.rebuildStatus = 422;
        PYTHON.rebuildBody = "{\"detail\":\"chunks 中存在重复的 chunk_id\",\"error\":\"HTTP_ERROR\"}";

        RebuildIndexRequest request = assembler.buildReadyRequest();

        InternalAiHttpException exception = assertThrows(InternalAiHttpException.class,
                () -> internalAiClient.rebuildIndex(request));
        assertEquals(422, exception.getStatusCode());
    }

    @Test
    void emptyRequestIsAcceptedByPythonContract() {
        PYTHON.rebuildBody = PythonFixtures.rebuildResponseJson(0, 0);

        RebuildIndexResponse response = internalAiClient.rebuildIndex(assembler.buildReadyRequest());

        assertTrue(PYTHON.lastRebuildJson.contains("\"documents\":[]"));
        assertEquals(0, response.chunkCount());
    }

    @Test
    void chunkRepositoryLoadsOnlyRequestedDocumentIds() {
        insertReadyDocumentWithChunks("doc-c1", 2);
        insertReadyDocumentWithChunks("doc-c2", 1);

        List<ChunkRecord> chunks = chunkRepository.findByDocumentIds(List.of("doc-c1"));

        assertEquals(2, chunks.size());
        for (ChunkRecord chunk : chunks) {
            assertEquals("doc-c1", chunk.documentId());
        }
        assertTrue(chunkRepository.findByDocumentIds(List.of()).isEmpty());
    }

    @Test
    void documentRepositoryFiltersByStatus() {
        insertDocument("doc-ready", DocumentStatus.READY);
        insertDocument("doc-failed", DocumentStatus.FAILED);

        List<String> readyIds = documentRepository.findByStatus(DocumentStatus.READY)
                .stream().map(DocumentRecord::id).toList();

        assertEquals(List.of("doc-ready"), readyIds);
    }
}
