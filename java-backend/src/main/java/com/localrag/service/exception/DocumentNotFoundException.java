package com.localrag.service.exception;

/**
 * 文档不存在（HTTP 404）。
 */
public class DocumentNotFoundException extends RuntimeException {

    public DocumentNotFoundException(String message) {
        super(message);
    }
}
