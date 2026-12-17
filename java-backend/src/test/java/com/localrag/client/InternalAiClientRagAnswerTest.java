package com.localrag.client;

import com.localrag.client.exception.InternalAiConnectionException;
import com.localrag.client.exception.InternalAiConnectTimeoutException;
import com.localrag.client.exception.InternalAiHttpException;
import com.localrag.client.exception.InternalAiInvalidResponseException;
import com.localrag.client.exception.InternalAiReadTimeoutException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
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
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link InternalAiClient#answerQuestion} 测试（S2：Java Client 层）。
 *
 * <p>使用本地 JDK {@link HttpServer} 桩模拟 Python 内部问答接口，不连接真实 Python 服务、
 * 不调用真实 Ollama。覆盖四个维度：</p>
 * <ul>
 *   <li>A 请求序列化：snake_case 字段名、不含 conversationId、值完整传递；</li>
 *   <li>B 正常响应反序列化：完整字段、sources、retrieval 聚合字段、未知字段兼容；</li>
 *   <li>C 可空字段：缺失/显式 null 均保持 null，绝不变成 0；</li>
 *   <li>D 异常处理：连接拒绝、连接超时、读取超时、422/500/502/503、空响应、非法 JSON、缺必需字段。</li>
 * </ul>
 */
class InternalAiClientRagAnswerTest {

    private static final String FULL_BODY = """
            {"answer":"这是回答","refused":false,"model":"qwen2.5:7b",
             "sources":[{"chunk_id":"doc-1:00000","document_id":"doc-1","source_file":"a.pdf",
                         "source_type":"pdf","page_number":3,"chunk_index":0,"start_offset":1024,
                         "end_offset":1300,"score":0.032786,"snippet":"来源片段"}],
             "retrieval":{"top_k":5,"candidate_k":20,"hits":1}}
            """;

    private HttpServer server;
    private int port;
    private volatile int responseStatus;
    private volatile String responseBody;
    private volatile long responseDelayMillis;
    private volatile String lastRequestBody;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(InternalAiClient.RAG_ANSWER_PATH, this::handle);
        server.start();
        port = server.getAddress().getPort();
        responseStatus = 200;
        responseBody = FULL_BODY;
        responseDelayMillis = 0;
        lastRequestBody = null;
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        lastRequestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String method = exchange.getRequestMethod();
        if (!"POST".equals(method)) {
            exchange.sendResponseHeaders(405, -1);
            exchange.close();
            return;
        }
        if (responseDelayMillis > 0) {
            try {
                Thread.sleep(responseDelayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(responseStatus, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private InternalAiClient clientFor(int targetPort, Duration readTimeout) {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(readTimeout);
        RestClient restClient = RestClient.builder()
                .requestFactory(factory)
                .baseUrl("http://127.0.0.1:" + targetPort)
                .build();
        return new InternalAiClient(restClient, new com.fasterxml.jackson.databind.ObjectMapper());
    }

    private InternalAiClient client() {
        return clientFor(port, Duration.ofSeconds(5));
    }

    private static RagAnswerRequest sampleRequest() {
        return new RagAnswerRequest("什么是检索增强生成？", 5, 20);
    }

    // ---------- A. 请求序列化 ----------

    @Test
    void requestUsesSnakeCaseFields() throws Exception {
        client().answerQuestion(sampleRequest());

        assertNotNull(lastRequestBody, "Python 未收到请求体");
        var node = new com.fasterxml.jackson.databind.ObjectMapper().readTree(lastRequestBody);
        List<String> names = new java.util.ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        names.sort(String::compareTo);
        assertEquals(List.of("candidate_k", "question", "top_k"), names,
                "请求字段必须与 Python 契约一致（snake_case）");
        assertEquals("什么是检索增强生成？", node.get("question").asText());
        assertEquals(5, node.get("top_k").asInt());
        assertEquals(20, node.get("candidate_k").asInt());
    }

    @Test
    void requestContainsNoConversationId() {
        client().answerQuestion(sampleRequest());

        assertFalse(lastRequestBody.contains("conversationId"), "请求不得包含 conversationId");
        assertFalse(lastRequestBody.contains("conversation_id"), "请求不得包含 conversation_id");
    }

    // ---------- B. 正常响应反序列化 ----------

    @Test
    void parsesFullAnswerResponse() {
        RagAnswerResponse response = client().answerQuestion(sampleRequest());

        assertEquals("这是回答", response.answer());
        assertFalse(response.refused());
        assertEquals("qwen2.5:7b", response.model());
        assertEquals(1, response.sources().size());
        RagSource source = response.sources().get(0);
        assertEquals("doc-1:00000", source.chunkId());
        assertEquals("doc-1", source.documentId());
        assertEquals("a.pdf", source.sourceFile());
        assertEquals("pdf", source.sourceType());
        assertEquals(3, source.pageNumber());
        assertEquals(0, source.chunkIndex());
        assertEquals(1024, source.startOffset());
        assertEquals(1300, source.endOffset());
        assertEquals(0.032786, source.score(), 1e-9);
        assertEquals("来源片段", source.snippet());
    }

    @Test
    void keepsRetrievalAggregateFields() {
        RagAnswerResponse response = client().answerQuestion(sampleRequest());

        Map<String, Object> retrieval = response.retrieval();
        assertNotNull(retrieval);
        assertEquals(5, ((Number) retrieval.get("top_k")).intValue());
        assertEquals(20, ((Number) retrieval.get("candidate_k")).intValue());
        assertEquals(1, ((Number) retrieval.get("hits")).intValue());
    }

    @Test
    void ignoresUnknownResponseFields() {
        responseBody = """
                {"answer":"回答","refused":false,"model":"m","sources":[],
                 "retrieval":{"hits":0},"latency_ms":123,"extra":{"k":"v"}}
                """;

        RagAnswerResponse response = client().answerQuestion(sampleRequest());

        assertEquals("回答", response.answer());
        assertTrue(response.sources().isEmpty());
    }

    @Test
    void parsesRefusalResponseWithEmptySources() {
        responseBody = """
                {"answer":"未检索到相关资料，无法根据当前知识库回答该问题。","refused":true,
                 "model":"qwen2.5:7b","sources":[],"retrieval":{"hits":0}}
                """;

        RagAnswerResponse response = client().answerQuestion(sampleRequest());

        assertTrue(response.refused());
        assertTrue(response.sources().isEmpty());
    }

    // ---------- C. 可空字段 ----------

    @Test
    void missingOptionalSourceFieldsStayNull() {
        responseBody = """
                {"answer":"回答","refused":false,"model":"m",
                 "sources":[{"chunk_id":"doc-1:00001","source_file":"b.txt","source_type":"txt"}],
                 "retrieval":{"hits":1}}
                """;

        RagSource source = client().answerQuestion(sampleRequest()).sources().get(0);

        assertEquals("doc-1:00001", source.chunkId());
        assertEquals("b.txt", source.sourceFile());
        assertNull(source.documentId(), "documentId 缺失时必须为 null");
        assertNull(source.pageNumber(), "pageNumber 缺失时必须为 null，不能是 0");
        assertNull(source.chunkIndex(), "chunkIndex 缺失时必须为 null，不能是 0");
        assertNull(source.startOffset(), "startOffset 缺失时必须为 null，不能是 0");
        assertNull(source.endOffset(), "endOffset 缺失时必须为 null，不能是 0");
        assertNull(source.score(), "score 缺失时必须为 null，不能是 0");
        assertNull(source.snippet(), "snippet 缺失时必须为 null");
    }

    @Test
    void explicitNullOptionalSourceFieldsStayNull() {
        responseBody = """
                {"answer":"回答","refused":false,"model":"m",
                 "sources":[{"chunk_id":"doc-1:00002","document_id":null,"source_file":"c.txt",
                             "source_type":"txt","page_number":null,"chunk_index":null,
                             "start_offset":null,"end_offset":null,"score":null,"snippet":null}],
                 "retrieval":null}
                """;

        RagAnswerResponse response = client().answerQuestion(sampleRequest());
        RagSource source = response.sources().get(0);

        assertNull(source.documentId());
        assertNull(source.pageNumber());
        assertNull(source.chunkIndex());
        assertNull(source.startOffset());
        assertNull(source.endOffset());
        assertNull(source.score());
        assertNull(source.snippet());
        assertNull(response.retrieval(), "retrieval 为显式 null 时应保持 null");
    }

    // ---------- D. 异常处理 ----------

    @Test
    void connectionRefusedIsWrapped() throws IOException {
        int freePort;
        try (ServerSocket socket = new ServerSocket(0)) {
            freePort = socket.getLocalPort();
        }

        assertThrows(InternalAiConnectionException.class,
                () -> clientFor(freePort, Duration.ofSeconds(1)).answerQuestion(sampleRequest()));
    }

    @Test
    void readTimeoutIsWrapped() {
        responseDelayMillis = 1500;

        assertThrows(InternalAiReadTimeoutException.class,
                () -> clientFor(port, Duration.ofMillis(300)).answerQuestion(sampleRequest()));
    }

    @Test
    void connectTimeoutIsWrapped() {
        // 10.255.255.1 为不可路由地址：连接不会被立即拒绝，由 connect timeout 收敛。
        // 该用例验证"连接超时"不被误判为读取超时或普通连接失败；若运行环境直接返回
        // ConnectException，则重复验证语义由 InternalAiExceptionMapperTest 覆盖。
        RestClient restClient = RestClient.builder()
                .requestFactory(new JdkClientHttpRequestFactory(
                        HttpClient.newBuilder().connectTimeout(Duration.ofMillis(300)).build()))
                .baseUrl("http://10.255.255.1:65000")
                .build();
        InternalAiClient unreachable = new InternalAiClient(
                restClient, new com.fasterxml.jackson.databind.ObjectMapper());

        assertThrows(InternalAiConnectTimeoutException.class,
                () -> unreachable.answerQuestion(sampleRequest()));
    }

    @Test
    void http422IsWrappedWithStatusCode() {
        responseStatus = 422;
        responseBody = "{\"detail\":\"question 不能为空\",\"error\":\"HTTP_ERROR\"}";

        InternalAiHttpException ex = assertThrows(InternalAiHttpException.class,
                () -> client().answerQuestion(sampleRequest()));
        assertEquals(422, ex.getStatusCode());
    }

    @Test
    void http500IsWrappedWithStatusCode() {
        responseStatus = 500;
        responseBody = "{\"detail\":\"内部服务错误\",\"error\":\"RuntimeError\"}";

        InternalAiHttpException ex = assertThrows(InternalAiHttpException.class,
                () -> client().answerQuestion(sampleRequest()));
        assertEquals(500, ex.getStatusCode());
    }

    @Test
    void http502IsWrappedWithStatusCode() {
        responseStatus = 502;
        responseBody = "{\"detail\":\"Ollama 不可用\",\"error\":\"HTTP_ERROR\"}";

        InternalAiHttpException ex = assertThrows(InternalAiHttpException.class,
                () -> client().answerQuestion(sampleRequest()));
        assertEquals(502, ex.getStatusCode());
        assertTrue(ex.getMessage().contains("502"));
    }

    @Test
    void http503IsWrappedWithStatusCode() {
        responseStatus = 503;
        responseBody = "{\"detail\":\"Embedding 模型未就绪\",\"error\":\"HTTP_ERROR\"}";

        InternalAiHttpException ex = assertThrows(InternalAiHttpException.class,
                () -> client().answerQuestion(sampleRequest()));
        assertEquals(503, ex.getStatusCode());
    }

    @Test
    void emptyBodyIsRejected() {
        responseBody = "";

        assertThrows(InternalAiInvalidResponseException.class,
                () -> client().answerQuestion(sampleRequest()));
    }

    @Test
    void invalidJsonIsRejected() {
        responseBody = "not-a-json";

        assertThrows(InternalAiInvalidResponseException.class,
                () -> client().answerQuestion(sampleRequest()));
    }

    @Test
    void missingAnswerFieldIsRejected() {
        responseBody = "{\"refused\":false,\"model\":\"m\",\"sources\":[]}";

        InternalAiInvalidResponseException ex = assertThrows(
                InternalAiInvalidResponseException.class,
                () -> client().answerQuestion(sampleRequest()));
        assertTrue(ex.getMessage().contains("answer"));
    }

    @Test
    void missingSourcesFieldIsRejected() {
        responseBody = "{\"answer\":\"回答\",\"refused\":false,\"model\":\"m\"}";

        InternalAiInvalidResponseException ex = assertThrows(
                InternalAiInvalidResponseException.class,
                () -> client().answerQuestion(sampleRequest()));
        assertTrue(ex.getMessage().contains("sources"));
    }

    @Test
    void missingRefusedFieldIsRejected() {
        responseBody = "{\"answer\":\"回答\",\"model\":\"m\",\"sources\":[]}";

        InternalAiInvalidResponseException ex = assertThrows(
                InternalAiInvalidResponseException.class,
                () -> client().answerQuestion(sampleRequest()));
        assertTrue(ex.getMessage().contains("refused"));
    }

    @Test
    void missingModelFieldIsRejected() {
        responseBody = "{\"answer\":\"回答\",\"refused\":false,\"sources\":[]}";

        InternalAiInvalidResponseException ex = assertThrows(
                InternalAiInvalidResponseException.class,
                () -> client().answerQuestion(sampleRequest()));
        assertTrue(ex.getMessage().contains("model"));
    }
}
