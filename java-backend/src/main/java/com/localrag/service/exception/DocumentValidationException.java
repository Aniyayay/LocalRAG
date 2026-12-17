package com.localrag.service.exception;

/**
 * 请求参数不合法（文件名/扩展名/空文件等，HTTP 400）。
 */
public class DocumentValidationException extends RuntimeException {

    public DocumentValidationException(String message) {
        super(message);
    }
}
