package com.localrag.controller;

import com.localrag.client.exception.InternalAiConnectTimeoutException;
import com.localrag.client.exception.InternalAiConnectionException;
import com.localrag.client.exception.InternalAiHttpException;
import com.localrag.client.exception.InternalAiInvalidResponseException;
import com.localrag.client.exception.InternalAiReadTimeoutException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 内部 AI 服务通信异常的统一出口。
 *
 * <p>只返回简洁的错误码与消息，不向浏览器暴露内部堆栈或本机敏感路径。</p>
 */
@RestControllerAdvice
public class InternalAiExceptionHandler {

    @ExceptionHandler(InternalAiConnectionException.class)
    public ResponseEntity<Map<String, Object>> handleUnavailable(InternalAiConnectionException ex) {
        return error(HttpStatus.BAD_GATEWAY, "INTERNAL_AI_UNAVAILABLE", ex.getMessage());
    }

    @ExceptionHandler(InternalAiConnectTimeoutException.class)
    public ResponseEntity<Map<String, Object>> handleConnectTimeout(InternalAiConnectTimeoutException ex) {
        return error(HttpStatus.GATEWAY_TIMEOUT, "INTERNAL_AI_CONNECT_TIMEOUT", ex.getMessage());
    }

    @ExceptionHandler(InternalAiReadTimeoutException.class)
    public ResponseEntity<Map<String, Object>> handleReadTimeout(InternalAiReadTimeoutException ex) {
        return error(HttpStatus.GATEWAY_TIMEOUT, "INTERNAL_AI_READ_TIMEOUT", ex.getMessage());
    }

    @ExceptionHandler(InternalAiHttpException.class)
    public ResponseEntity<Map<String, Object>> handleHttpError(InternalAiHttpException ex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", "INTERNAL_AI_HTTP_ERROR");
        body.put("upstreamStatus", ex.getStatusCode());
        body.put("message", ex.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(body);
    }

    @ExceptionHandler(InternalAiInvalidResponseException.class)
    public ResponseEntity<Map<String, Object>> handleInvalidResponse(InternalAiInvalidResponseException ex) {
        return error(HttpStatus.BAD_GATEWAY, "INTERNAL_AI_INVALID_RESPONSE", ex.getMessage());
    }

    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", code);
        body.put("message", message);
        return ResponseEntity.status(status).body(body);
    }
}
