package com.localrag.client.exception;

/**
 * 内部 AI 服务通信异常的基类。
 */
public class InternalAiException extends RuntimeException {

    public InternalAiException(String message) {
        super(message);
    }

    public InternalAiException(String message, Throwable cause) {
        super(message, cause);
    }
}
