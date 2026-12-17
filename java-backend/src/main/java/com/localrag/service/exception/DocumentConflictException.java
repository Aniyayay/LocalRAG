package com.localrag.service.exception;

/**
 * 文档当前状态不允许执行该操作（HTTP 409），例如处理中的文档被删除。
 */
public class DocumentConflictException extends RuntimeException {

    public DocumentConflictException(String message) {
        super(message);
    }
}
