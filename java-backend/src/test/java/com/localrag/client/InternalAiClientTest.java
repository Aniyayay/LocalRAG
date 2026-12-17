package com.localrag.client;

import com.localrag.client.exception.InternalAiConnectionException;
import com.localrag.client.exception.InternalAiHttpException;
import com.localrag.client.exception.InternalAiInvalidResponseException;
import com.localrag.client.exception.InternalAiReadTimeoutException;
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
import java.nio.charset.StandardCharsets;
import java.net.http.HttpClient;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 内部 AI 客户端测试：使用本地 JDK HttpServer 模拟 Python 服务，
 * 不依赖用户正在运行的真实 Python 服务。
 */
class InternalAiClientTest {

    private static final String OK_BODY = """
            {"status":"ok","service":{"name":"localrag-internal-ai","version":"0.1.0"},
             "embedding":{"model":"bge-small-zh-v1.5","loaded":true,"error":null},
             "index":{"document_count":3,"chunk_count":7,"faiss_ready":true,"bm25_ready":true},
             "ollama":{"reachable":true,"version":"0.5.11","error":null}}
            """;

    private static final String DEGRADED_BODY = """
            {"status":"degraded","service":{"name":"localrag-internal-ai","version":"0.1.0"},
             "embedding":{"model":"bge-small-zh-v1.5","loaded":true,"error":null},
             "index":{"document_count":0,"chunk_count":0,"faiss_ready":false,"bm25_ready":false},
             "ollama":{"reachable":false,"version":null,"error":"无法连接本地 Ollama"}}
            """;

    private HttpServer server;
    private int port;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        port = server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    private void respond(int status, String body) {
        server.createContext(InternalAiClient.HEALTH_PATH, exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
    }

    private void respondAfterDelay(int status, String body, long delayMillis) {
        server.createContext(InternalAiClient.HEALTH_PATH, exchange -> {
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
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

    @Test
    void okResponseMapsAllFields() {
        respond(200, OK_BODY);

        InternalHealthResponse response = clientFor(port, Duration.ofSeconds(2)).health();

        assertEquals("ok", response.status());
        assertEquals("localrag-internal-ai", response.service().name());
        assertEquals("0.1.0", response.service().version());
        assertEquals("bge-small-zh-v1.5", response.embedding().model());
        assertTrue(response.embedding().loaded());
        assertNull(response.embedding().error());
        assertEquals(3, response.index().documentCount());
        assertEquals(7, response.index().chunkCount());
        assertTrue(response.index().faissReady());
        assertTrue(response.index().bm25Ready());
        assertTrue(response.ollama().reachable());
        assertEquals("0.5.11", response.ollama().version());
    }

    @Test
    void degradedResponseRetainsStatusAndErrors() {
        respond(200, DEGRADED_BODY);

        InternalHealthResponse response = clientFor(port, Duration.ofSeconds(2)).health();

        assertEquals("degraded", response.status());
        assertFalse(response.ollama().reachable());
        assertNull(response.ollama().version());
        assertEquals("无法连接本地 Ollama", response.ollama().error());
        assertEquals(0, response.index().documentCount());
    }

    @Test
    void non2xxResponseThrowsHttpException() {
        respond(500, "{\"error\":\"boom\"}");

        InternalAiHttpException ex = assertThrows(InternalAiHttpException.class,
                () -> clientFor(port, Duration.ofSeconds(2)).health());
        assertEquals(500, ex.getStatusCode());
    }

    @Test
    void invalidJsonThrowsInvalidResponseException() {
        respond(200, "not-json");

        assertThrows(InternalAiInvalidResponseException.class,
                () -> clientFor(port, Duration.ofSeconds(2)).health());
    }

    @Test
    void missingRequiredFieldsThrowsInvalidResponseException() {
        String missingService = """
                {"status":"ok","embedding":{"model":"bge-small-zh-v1.5","loaded":true,"error":null},
                 "index":{"document_count":0,"chunk_count":0,"faiss_ready":false,"bm25_ready":false},
                 "ollama":{"reachable":true,"version":"0.5.11","error":null}}
                """;
        respond(200, missingService);

        InternalAiInvalidResponseException ex = assertThrows(InternalAiInvalidResponseException.class,
                () -> clientFor(port, Duration.ofSeconds(2)).health());
        assertTrue(ex.getMessage().contains("service"));
    }

    @Test
    void readTimeoutThrowsReadTimeoutException() {
        respondAfterDelay(200, OK_BODY, 1500);

        assertThrows(InternalAiReadTimeoutException.class,
                () -> clientFor(port, Duration.ofMillis(300)).health());
    }

    @Test
    void connectionRefusedThrowsConnectionException() throws IOException {
        int freePort;
        try (ServerSocket socket = new ServerSocket(0)) {
            freePort = socket.getLocalPort();
        }

        assertThrows(InternalAiConnectionException.class,
                () -> clientFor(freePort, Duration.ofSeconds(1)).health());
    }
}
