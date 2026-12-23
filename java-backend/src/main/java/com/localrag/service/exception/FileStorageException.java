package com.localrag.service.exception;

/**
 * 本地文件存储操作失败（HTTP 500）。
 */
public class FileStorageException extends RuntimeException {

    public FileStorageException(String message, Throwable cause) {
        super(message, cause);
    }

    public FileStorageException(String message) {
        super(message);
    }
}
