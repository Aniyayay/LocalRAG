package com.localrag.controller;

import com.localrag.service.exception.OllamaConsistencyException;
import com.localrag.service.exception.OllamaModelNotFoundException;
import com.localrag.service.exception.OllamaModelValidationException;
import com.localrag.service.exception.OllamaPersistenceException;
import com.localrag.service.exception.OllamaSwitchBusyException;
import com.localrag.service.exception.OllamaUnavailableException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Ollama 相关业务异常的统一出口（PHASE 6-D-2）。
 *
 * <p>与既有 {@link DocumentExceptionHandler} / {@link InternalAiExceptionHandler} 并列，
 * 只处理本阶段新增的领域异常，不改变任何既有错误映射。</p>
 *
 * <p>状态码约定：</p>
 * <ul>
 *   <li>400 {@code VALIDATION_ERROR}：模型名非法；</li>
 *   <li>409 {@code SWITCH_BUSY}：并发切换或内部服务拒绝切换；</li>
 *   <li>422 {@code MODEL_NOT_INSTALLED}：模型未安装（不会自动下载）；</li>
 *   <li>503 {@code OLLAMA_UNAVAILABLE}：Ollama 不可用/配置非法，运行时模型<b>未</b>变更；</li>
 *   <li>500 {@code CONFIG_PERSIST_FAILED}：持久化失败但<b>已回滚</b>（附 {@code rolledBack=true}）；</li>
 *   <li>500 {@code CONSISTENCY_BROKEN}：回滚也失败，运行时与配置可能不一致，
 *       此时 {@code /api/ollama/status} 的 Q&amp;A READY 恒为 false。</li>
 * </ul>
 *
 * <p>响应体只含错误码与可读消息（必要时附布尔证据字段），不暴露本机路径或堆栈。</p>
 */
@RestControllerAdvice
public class OllamaExceptionHandler {

    @ExceptionHandler(OllamaModelValidationException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(OllamaModelValidationException ex) {
        return error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", ex.getMessage());
    }

    @ExceptionHandler(OllamaSwitchBusyException.class)
    public ResponseEntity<Map<String, Object>> handleBusy(OllamaSwitchBusyException ex) {
        return error(HttpStatus.CONFLICT, "SWITCH_BUSY", ex.getMessage());
    }

    @ExceptionHandler(OllamaModelNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleModelNotFound(OllamaModelNotFoundException ex) {
        return error(HttpStatus.UNPROCESSABLE_ENTITY, "MODEL_NOT_INSTALLED", ex.getMessage());
    }

    @ExceptionHandler(OllamaUnavailableException.class)
    public ResponseEntity<Map<String, Object>> handleUnavailable(OllamaUnavailableException ex) {
        return error(HttpStatus.SERVICE_UNAVAILABLE, "OLLAMA_UNAVAILABLE", ex.getMessage());
    }

    @ExceptionHandler(OllamaPersistenceException.class)
    public ResponseEntity<Map<String, Object>> handlePersistence(OllamaPersistenceException ex) {
        Map<String, Object> body = baseBody("CONFIG_PERSIST_FAILED", ex.getMessage());
        body.put("rolledBack", ex.isRolledBack());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body);
    }

    @ExceptionHandler(OllamaConsistencyException.class)
    public ResponseEntity<Map<String, Object>> handleConsistency(OllamaConsistencyException ex) {
        Map<String, Object> body = baseBody("CONSISTENCY_BROKEN", ex.getMessage());
        body.put("rolledBack", false);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body);
    }

    private static Map<String, Object> baseBody(String code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", code);
        body.put("message", message);
        return body;
    }

    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(baseBody(code, message));
    }
}
