package com.localrag.controller;

import com.localrag.client.InternalAiClient;
import com.localrag.client.InternalHealthResponse;
import com.localrag.client.exception.InternalAiConnectTimeoutException;
import com.localrag.client.exception.InternalAiConnectionException;
import com.localrag.client.exception.InternalAiHttpException;
import com.localrag.client.exception.InternalAiInvalidResponseException;
import com.localrag.client.exception.InternalAiReadTimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.net.ConnectException;

import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 内部 AI 状态接口测试：验证成功映射与各类通信异常到 HTTP 错误码的转换。
 */
@WebMvcTest(InternalAiController.class)
class InternalAiControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private InternalAiClient internalAiClient;

    private static InternalHealthResponse sampleHealth() {
        return new InternalHealthResponse(
                "ok",
                new InternalHealthResponse.ServiceInfo("localrag-internal-ai", "0.1.0"),
                new InternalHealthResponse.EmbeddingInfo("bge-small-zh-v1.5", true, null),
                new InternalHealthResponse.IndexInfo(3, 7, true, true),
                new InternalHealthResponse.OllamaInfo(true, "0.5.11", null)
        );
    }

    @Test
    void returnsPythonHealthWhenAvailable() throws Exception {
        given(internalAiClient.health()).willReturn(sampleHealth());

        mockMvc.perform(get("/api/internal/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.health.status").value("ok"))
                .andExpect(jsonPath("$.health.service.name").value("localrag-internal-ai"))
                .andExpect(jsonPath("$.health.index.document_count").value(3))
                .andExpect(jsonPath("$.health.index.chunk_count").value(7))
                .andExpect(jsonPath("$.health.ollama.reachable").value(true));
    }

    @Test
    void connectionFailureMapsTo502() throws Exception {
        willThrow(new InternalAiConnectionException("无法连接内部 AI 服务，连接被拒绝或不可达", new ConnectException("refused")))
                .given(internalAiClient).health();

        mockMvc.perform(get("/api/internal/health"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("INTERNAL_AI_UNAVAILABLE"));
    }

    @Test
    void connectTimeoutMapsTo504() throws Exception {
        willThrow(new InternalAiConnectTimeoutException("连接内部 AI 服务超时", new RuntimeException("timeout")))
                .given(internalAiClient).health();

        mockMvc.perform(get("/api/internal/health"))
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.error").value("INTERNAL_AI_CONNECT_TIMEOUT"));
    }

    @Test
    void readTimeoutMapsTo504() throws Exception {
        willThrow(new InternalAiReadTimeoutException("读取内部 AI 服务响应超时", new RuntimeException("timeout")))
                .given(internalAiClient).health();

        mockMvc.perform(get("/api/internal/health"))
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.error").value("INTERNAL_AI_READ_TIMEOUT"));
    }

    @Test
    void pythonNon2xxMapsTo502() throws Exception {
        willThrow(new InternalAiHttpException(503, "内部 AI 服务返回 HTTP 503", new RuntimeException("upstream")))
                .given(internalAiClient).health();

        mockMvc.perform(get("/api/internal/health"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("INTERNAL_AI_HTTP_ERROR"))
                .andExpect(jsonPath("$.upstreamStatus").value(503));
    }

    @Test
    void invalidResponseMapsTo502() throws Exception {
        willThrow(new InternalAiInvalidResponseException("内部 AI 服务响应缺少必要字段: service"))
                .given(internalAiClient).health();

        mockMvc.perform(get("/api/internal/health"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("INTERNAL_AI_INVALID_RESPONSE"));
    }
}
