package com.localrag.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.localrag.client.exception.InternalAiConnectionException;
import com.localrag.client.exception.InternalAiHttpException;
import com.localrag.client.exception.InternalAiInvalidResponseException;
import com.localrag.client.exception.InternalAiReadTimeoutException;
import com.localrag.support.MockPythonServer;
import com.localrag.support.PythonFixtures;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Java → Python 全量索引重建客户端测试。
 *
 * <p>使用 JDK HttpServer（{@link MockPythonServer} 与本类内置的延迟服务器）模拟
 * Python 内部服务，不依赖真实 Python 进程、真实数据库或真实索引。</p>
 */
class InternalAiClientRebuildTest {

    private static MockPythonServer python;

    @BeforeAll
    static void startPythonStub() throws IOException {
        python = new MockPythonServer();
    }

    @AfterAll
    static void stopPythonStub() {
        python.close();
    }

    @BeforeEach
    void resetStub() {
        python.reset();
    }

    // ---------- 辅助 ----------

    private static InternalAiClient clientFor(String baseUrl, Duration readTimeout) {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(readTimeout);
        RestClient restClient = RestClient.builder()
                .requestFactory(factory)
                .baseUrl(baseUrl)
                .build();
        return new InternalAiClient(restClient, new ObjectMapper());
    }

    private static InternalAiClient client() {
        return clientFor(python.baseUrl(), Duration.ofSeconds(5));
    }

    private static RebuildIndexRequest oneDocumentRequest() {
        RebuildChunk chunk = new RebuildChunk(
                "doc-a:00000", 0, "第一块文本", "a.txt", "txt", 1, 0, 5,
                Map.of("k", "v"), PythonFixtures.base64Embedding());
        return new RebuildIndexRequest(List.of(new RebuildDocument("doc-a", List.of(chunk))));
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        Iterator<String> iterator = node.fieldNames();
        iterator.forEachRemaining(names::add);
        names.sort(String::compareTo);
        return names;
    }

    // ---------- 成功路径 ----------

    @Test
    void rebuildSuccessParsesCountsAndIndexStatus() {
        python.rebuildBody = PythonFixtures.rebuildResponseJson(2, 5);

        RebuildIndexResponse response = client().rebuildIndex(oneDocumentRequest());

        assertEquals(2, response.documentCount());
        assertEquals(5, response.chunkCount());
        assertEquals(2, response.index().documentCount());
        assertEquals(5, response.index().chunkCount());
        assertTrue(response.index().faissReady());
        assertTrue(response.index().bm25Ready());
        assertTrue(response.index().indexBuilt());
        assertTrue(response.index().embeddingLoaded());
    }

    @Test
    void rebuildRequestUsesExactPythonContractFieldNames() throws IOException {
        python.rebuildBody = PythonFixtures.rebuildResponseJson(1, 1);

        client().rebuildIndex(oneDocumentRequest());

        JsonNode root = new ObjectMapper().readTree(python.lastRebuildJson);
        assertEquals(List.of("documents"), fieldNames(root));
        JsonNode document = root.get("documents").get(0);
        assertEquals(List.of("chunks", "document_id"), fieldNames(document));
        assertEquals("doc-a", document.get("document_id").asText());
        JsonNode chunk = document.get("chunks").get(0);
        assertEquals(List.of("chunk_id", "chunk_index", "embedding_base64", "end_offset",
                "metadata", "page_number", "source_file", "source_type", "start_offset", "text"),
                fieldNames(chunk));
        assertEquals("doc-a:00000", chunk.get("chunk_id").asText());
        assertEquals(0, chunk.get("chunk_index").asInt());
        assertEquals("第一块文本", chunk.get("text").asText());
        assertEquals("a.txt", chunk.get("source_file").asText());
        assertEquals("txt", chunk.get("source_type").asText());
        assertEquals(1, chunk.get("page_number").asInt());
        assertEquals(0, chunk.get("start_offset").asInt());
        assertEquals(5, chunk.get("end_offset").asInt());
        assertEquals("v", chunk.get("metadata").get("k").asText());
        assertEquals(2048, Base64.getDecoder()
                .decode(chunk.get("embedding_base64").asText()).length);
    }

    @Test
    void rebuildEmptyDocumentListIsSentAsEmptyArray() throws IOException {
        python.rebuildBody = PythonFixtures.rebuildResponseJson(0, 0);

        RebuildIndexResponse response = client().rebuildIndex(new RebuildIndexRequest(List.of()));

        JsonNode root = new ObjectMapper().readTree(python.lastRebuildJson);
        assertTrue(root.get("documents").isArray());
        assertEquals(0, root.get("documents").size());
        assertEquals(0, response.documentCount());
        assertEquals(0, response.chunkCount());
    }

    // ---------- Python 业务错误 ----------

    @Test
    void rebuildHttp422SurfacesStatus() {
        python.rebuildStatus = 422;
        python.rebuildBody = "{\"detail\":\"embedding 长度必须为 2048 字节\",\"error\":\"HTTP_ERROR\"}";

        InternalAiHttpException exception = assertThrows(InternalAiHttpException.class,
                () -> client().rebuildIndex(oneDocumentRequest()));

        assertEquals(422, exception.getStatusCode());
        assertTrue(exception.getMessage().contains("422"));
    }

    @Test
    void rebuildHttp500SurfacesStatus() {
        python.rebuildStatus = 500;
        python.rebuildBody = "{\"detail\":\"内部服务错误\",\"error\":\"RuntimeError\"}";

        InternalAiHttpException exception = assertThrows(InternalAiHttpException.class,
                () -> client().rebuildIndex(oneDocumentRequest()));

        assertEquals(500, exception.getStatusCode());
    }

    // ---------- 响应结构异常 ----------

    @Test
    void rebuildInvalidJsonThrows() {
        python.rebuildBody = "not-a-json";

        assertThrows(InternalAiInvalidResponseException.class,
                () -> client().rebuildIndex(oneDocumentRequest()));
    }

    @Test
    void rebuildEmptyBodyThrows() {
        python.rebuildBody = "";

        assertThrows(InternalAiInvalidResponseException.class,
                () -> client().rebuildIndex(oneDocumentRequest()));
    }

    @Test
    void rebuildResponseMissingIndexThrows() {
        python.rebuildBody = "{\"document_count\":1,\"chunk_count\":1}";

        InternalAiInvalidResponseException exception = assertThrows(
                InternalAiInvalidResponseException.class,
                () -> client().rebuildIndex(oneDocumentRequest()));
        assertTrue(exception.getMessage().contains("index"));
    }

    @Test
    void rebuildResponseMissingNestedIndexFieldThrows() {
        python.rebuildBody = "{\"document_count\":1,\"chunk_count\":1,"
                + "\"index\":{\"document_count\":1,\"chunk_count\":1,\"faiss_ready\":true}}";

        InternalAiInvalidResponseException exception = assertThrows(
                InternalAiInvalidResponseException.class,
                () -> client().rebuildIndex(oneDocumentRequest()));
        assertTrue(exception.getMessage().contains("bm25_ready"));
    }

    // ---------- 网络异常 ----------

    @Test
    void rebuildConnectionRefusedThrows() throws IOException {
        int freePort;
        try (ServerSocket socket = new ServerSocket(0)) {
            freePort = socket.getLocalPort();
        }
        InternalAiClient client = clientFor("http://127.0.0.1:" + freePort, Duration.ofSeconds(2));

        assertThrows(InternalAiConnectionException.class,
                () -> client.rebuildIndex(oneDocumentRequest()));
    }

    @Test
    void rebuildReadTimeoutThrows() throws IOException {
        HttpServer slowServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        slowServer.createContext(InternalAiClient.REBUILD_PATH, exchange -> {
            try {
                Thread.sleep(1500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = PythonFixtures.rebuildResponseJson(0, 0).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        slowServer.start();
        try {
            int port = slowServer.getAddress().getPort();
            InternalAiClient client = clientFor("http://127.0.0.1:" + port, Duration.ofMillis(300));
            assertThrows(InternalAiReadTimeoutException.class,
                    () -> client.rebuildIndex(oneDocumentRequest()));
        } finally {
            slowServer.stop(0);
        }
    }

    @Test
    void rebuildDoesNotSendRequestBodyTwiceOrAlterEmbeddingBytes() throws IOException {
        byte[] original = PythonFixtures.embeddingBytes();
        RebuildChunk chunk = new RebuildChunk("doc-b:00000", 0, "内容", "b.txt", "txt", 1, 0, 2,
                Map.of(), Base64.getEncoder().encodeToString(original));
        python.rebuildBody = PythonFixtures.rebuildResponseJson(1, 1);

        client().rebuildIndex(new RebuildIndexRequest(List.of(
                new RebuildDocument("doc-b", List.of(chunk)))));

        JsonNode root = new ObjectMapper().readTree(python.lastRebuildJson);
        byte[] sent = Base64.getDecoder()
                .decode(root.get("documents").get(0).get("chunks").get(0).get("embedding_base64").asText());
        assertEquals(1, root.get("documents").size());
        assertArrayEquals(original, sent, "embedding 字节必须原样传输");
    }

    @AfterEach
    void ensureNoStrayState() {
        python.reset();
    }
}
