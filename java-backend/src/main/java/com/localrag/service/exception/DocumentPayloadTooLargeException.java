package com.localrag.service.exception;

/**
 * 文件超过上传大小限制（HTTP 413）。
 */
public class DocumentPayloadTooLargeException extends RuntimeException {

    public DocumentPayloadTooLargeException(String message) {
        super(message);
    }
}
