package com.localrag.client;

import com.localrag.client.exception.InternalAiConnectionException;
import com.localrag.client.exception.InternalAiHttpException;
import com.localrag.client.exception.InternalAiInvalidResponseException;
import com.localrag.client.exception.InternalAiReadTimeoutException;
import com.localrag.support.MockPythonServer;
import com.localrag.support.PythonFixtures;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code InternalAiClient.indexStatus()} 测试：成功解析与各类失败隔离。
 *
 * <p>使用 JDK HttpServer 模拟 Python 内部服务，不依赖真实 Python 进程。</p>
 */
class InternalAiClientIndexStatusTest {

    private static MockPythonServer python;

    @BeforeAll
    static void startStub() throws IOException {
        python = new MockPythonServer();
    }

    @AfterAll
    static void stopStub() {
        python.close();
    }

    @BeforeEach
    void resetStub() {
        python.reset();
    }

    private static InternalAiClient clientFor(String baseUrl, Duration readTimeout) {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(readTimeout);
        RestClient restClient = RestClient.builder()
                .requestFactory(factory)
                .baseUrl(baseUrl)
                .build();
        return new InternalAiClient(restClient, new com.fasterxml.jackson.databind.ObjectMapper());
    }

    private static InternalAiClient client() {
        return clientFor(python.baseUrl(), Duration.ofSeconds(5));
    }

    @Test
    void parsesAllIndexStatusFields() {
        python.indexStatusQueryBody = PythonFixtures.indexStatusJson(2, 5, true, true);

        IndexStatus status = client().indexStatus();

        assertEquals(2, status.documentCount());
        assertEquals(5, status.chunkCount());
        assertTrue(status.faissReady());
        assertTrue(status.bm25Ready());
        assertTrue(status.indexBuilt());
        assertTrue(status.embeddingLoaded());
        assertEquals(1, python.indexStatusQueries.get());
    }

    @Test
    void emptyIndexReportsNotReadyFlags() {
        python.indexStatusQueryBody = PythonFixtures.indexStatusJson(0, 0, true, true);

        IndexStatus status = client().indexStatus();

        assertEquals(0, status.documentCount());
        assertEquals(0, status.chunkCount());
        assertEquals(Boolean.FALSE, status.faissReady());
        assertEquals(Boolean.FALSE, status.bm25Ready());
        assertEquals(Boolean.TRUE, status.indexBuilt());
    }

    @Test
    void httpErrorSurfacesStatus() {
        python.indexStatusQueryStatus = 500;
        python.indexStatusQueryBody = "{\"detail\":\"内部服务错误\",\"error\":\"RuntimeError\"}";

        InternalAiHttpException exception = assertThrows(InternalAiHttpException.class,
                () -> client().indexStatus());

        assertEquals(500, exception.getStatusCode());
    }

    @Test
    void invalidJsonIsRejected() {
        python.indexStatusQueryBody = "not-a-json";

        assertThrows(InternalAiInvalidResponseException.class, () -> client().indexStatus());
    }

    @Test
    void emptyBodyIsRejected() {
        python.indexStatusQueryBody = "";

        assertThrows(InternalAiInvalidResponseException.class, () -> client().indexStatus());
    }

    @Test
    void missingFieldsAreRejected() {
        python.indexStatusQueryBody = "{\"document_count\":1,\"chunk_count\":1}";

        InternalAiInvalidResponseException exception = assertThrows(
                InternalAiInvalidResponseException.class, () -> client().indexStatus());
        assertTrue(exception.getMessage().contains("faiss_ready"));
    }

    @Test
    void connectionRefusedIsWrapped() throws IOException {
        int freePort;
        try (ServerSocket socket = new ServerSocket(0)) {
            freePort = socket.getLocalPort();
        }
        InternalAiClient client = clientFor("http://127.0.0.1:" + freePort, Duration.ofSeconds(2));

        assertThrows(InternalAiConnectionException.class, client::indexStatus);
    }

    @Test
    void readTimeoutIsWrapped() throws IOException {
        HttpServer slowServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        slowServer.createContext(InternalAiClient.INDEX_STATUS_PATH, exchange -> {
            try {
                Thread.sleep(1500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = PythonFixtures.indexStatusJson(0, 0, true, true)
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        slowServer.start();
        try {
            InternalAiClient client = clientFor(
                    "http://127.0.0.1:" + slowServer.getAddress().getPort(), Duration.ofMillis(300));
            assertThrows(InternalAiReadTimeoutException.class, client::indexStatus);
        } finally {
            slowServer.stop(0);
        }
    }
}
