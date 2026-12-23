package com.localrag.service.exception;

/**
 * 文档处理结果不合法或为空（HTTP 422）。
 */
public class DocumentProcessingException extends RuntimeException {

    public DocumentProcessingException(String message) {
        super(message);
    }

    public DocumentProcessingException(String message, Throwable cause) {
        super(message, cause);
    }
}
