package com.localrag.controller;

import com.localrag.client.exception.InternalAiConnectionException;
import com.localrag.client.exception.InternalAiHttpException;
import com.localrag.service.exception.ChatValidationException;
import com.localrag.service.exception.DocumentNotFoundException;
import com.localrag.service.exception.DocumentValidationException;
import com.localrag.service.exception.ServiceNotReadyException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.net.ConnectException;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * S3：错误映射测试。
 *
 * <p>直接调用既有 {@code @RestControllerAdvice} 的处理方法（不启动 MVC 容器、不加载 Spring 上下文）：
 * ① 新增 {@link ChatValidationException} → {@code 400 VALIDATION_ERROR}；
 * ② 现有文档接口异常映射不回归；
 * ③ 现有内部 AI 接口异常映射不回归。</p>
 */
class ErrorMappingChatValidationTest {

    private final DocumentExceptionHandler documentHandler = new DocumentExceptionHandler();
    private final InternalAiExceptionHandler internalAiHandler = new InternalAiExceptionHandler();

    private static void assertError(ResponseEntity<Map<String, Object>> response,
                                    HttpStatus expectedStatus, String expectedCode) {
        assertEquals(expectedStatus, response.getStatusCode());
        Map<String, Object> body = response.getBody();
        assertEquals(expectedCode, body.get("error"));
    }

    // ---------- 新增：ChatValidationException → 400 ----------

    @Test
    void chatValidationMapsTo400WithValidationErrorCode() {
        ResponseEntity<Map<String, Object>> response = documentHandler.handleChatValidation(
                new ChatValidationException("问题不能为空"));

        assertError(response, HttpStatus.BAD_REQUEST, "VALIDATION_ERROR");
        assertEquals("问题不能为空", response.getBody().get("message"));
    }

    @Test
    void chatValidationKeepsExactMessage() {
        String message = "candidateK 必须大于或等于 topK";
        ResponseEntity<Map<String, Object>> response = documentHandler.handleChatValidation(
                new ChatValidationException(message));

        assertEquals(message, response.getBody().get("message"));
        assertEquals("VALIDATION_ERROR", response.getBody().get("error"));
    }

    // ---------- 回归：文档接口映射不变 ----------

    @Test
    void documentNotFoundMappingUnchanged() {
        ResponseEntity<Map<String, Object>> response = documentHandler.handleNotFound(
                new DocumentNotFoundException("文档不存在: doc-1"));

        assertError(response, HttpStatus.NOT_FOUND, "NOT_FOUND");
    }

    @Test
    void documentValidationMappingUnchanged() {
        ResponseEntity<Map<String, Object>> response = documentHandler.handleValidation(
                new DocumentValidationException("上传文件为空"));

        assertError(response, HttpStatus.BAD_REQUEST, "VALIDATION_ERROR");
    }

    @Test
    void serviceNotReadyMappingUnchanged() {
        ResponseEntity<Map<String, Object>> response = documentHandler.handleNotReady(
                new ServiceNotReadyException("启动恢复进行中"));

        assertError(response, HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_NOT_READY");
        assertEquals("启动恢复进行中", response.getBody().get("message"));
    }

    // ---------- 回归：内部 AI 接口映射不变 ----------

    @Test
    void internalAiUnavailableMappingUnchanged() {
        ResponseEntity<Map<String, Object>> response = internalAiHandler.handleUnavailable(
                new InternalAiConnectionException("连接失败", new ConnectException("refused")));

        assertError(response, HttpStatus.BAD_GATEWAY, "INTERNAL_AI_UNAVAILABLE");
    }

    @Test
    void internalAiHttpErrorMappingKeepsUpstreamStatus() {
        ResponseEntity<Map<String, Object>> response = internalAiHandler.handleHttpError(
                new InternalAiHttpException(502, "内部 AI 服务返回 HTTP 502", new RuntimeException("boom")));

        assertError(response, HttpStatus.BAD_GATEWAY, "INTERNAL_AI_HTTP_ERROR");
        assertEquals(502, response.getBody().get("upstreamStatus"));
    }
}
