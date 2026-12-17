package com.localrag.controller;

import com.localrag.service.exception.ChatValidationException;
import com.localrag.service.exception.DocumentConflictException;
import com.localrag.service.exception.DocumentNotFoundException;
import com.localrag.service.exception.DocumentPayloadTooLargeException;
import com.localrag.service.exception.DocumentProcessingException;
import com.localrag.service.exception.DocumentValidationException;
import com.localrag.service.exception.FileStorageException;
import com.localrag.service.exception.ServiceNotReadyException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 文档管理业务异常的统一出口。
 *
 * <p>只返回错误码与消息，不向浏览器暴露内部堆栈或本机路径。</p>
 */
@RestControllerAdvice
public class DocumentExceptionHandler {

    @ExceptionHandler(DocumentNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNotFound(DocumentNotFoundException ex) {
        return error(HttpStatus.NOT_FOUND, "NOT_FOUND", ex.getMessage());
    }

    @ExceptionHandler(DocumentValidationException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(DocumentValidationException ex) {
        return error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", ex.getMessage());
    }

    @ExceptionHandler(DocumentPayloadTooLargeException.class)
    public ResponseEntity<Map<String, Object>> handleTooLarge(DocumentPayloadTooLargeException ex) {
        return error(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE", ex.getMessage());
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> handleMultipartTooLarge(MaxUploadSizeExceededException ex) {
        return error(HttpStatus.PAYLOAD_TOO_LARGE, "PAYLOAD_TOO_LARGE", "上传文件超过大小限制");
    }

    @ExceptionHandler(DocumentConflictException.class)
    public ResponseEntity<Map<String, Object>> handleConflict(DocumentConflictException ex) {
        return error(HttpStatus.CONFLICT, "CONFLICT", ex.getMessage());
    }

    @ExceptionHandler(DocumentProcessingException.class)
    public ResponseEntity<Map<String, Object>> handleProcessing(DocumentProcessingException ex) {
        return error(HttpStatus.UNPROCESSABLE_ENTITY, "PROCESSING_FAILED", ex.getMessage());
    }

    @ExceptionHandler(FileStorageException.class)
    public ResponseEntity<Map<String, Object>> handleFileStorage(FileStorageException ex) {
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "FILE_STORAGE_ERROR",
                "文档文件存储失败，请稍后重试");
    }

    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<Map<String, Object>> handleDatabase(DataAccessException ex) {
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "DATABASE_ERROR",
                "数据库操作失败，请稍后重试");
    }

    /**
     * 业务尚未就绪（启动恢复未完成或恢复失败）统一返回 503 + SERVICE_NOT_READY。
     *
     * <p>由业务就绪门闸拦截器抛出，消息中携带具体原因（例如索引重建失败），
     * 避免调用方把"服务未就绪"误判为正常的空结果。</p>
     */
    @ExceptionHandler(ServiceNotReadyException.class)
    public ResponseEntity<Map<String, Object>> handleNotReady(ServiceNotReadyException ex) {
        return error(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_NOT_READY", ex.getMessage());
    }

    /**
     * 问答请求参数不合法统一返回 400 + VALIDATION_ERROR（PHASE 4.1-A / S3）。
     *
     * <p>由 {@code ChatRequestValidator} 抛出，响应体结构与既有错误完全一致，
     * 不改变文档接口与内部 AI 接口的既有异常语义。</p>
     */
    @ExceptionHandler(ChatValidationException.class)
    public ResponseEntity<Map<String, Object>> handleChatValidation(ChatValidationException ex) {
        return error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", ex.getMessage());
    }

    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", code);
        body.put("message", message);
        return ResponseEntity.status(status).body(body);
    }
}
