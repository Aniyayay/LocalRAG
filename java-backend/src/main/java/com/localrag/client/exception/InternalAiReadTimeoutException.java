package com.localrag.client.exception;

/**
 * 读取内部 AI 服务响应超时。
 */
public class InternalAiReadTimeoutException extends InternalAiException {

    public InternalAiReadTimeoutException(String message, Throwable cause) {
        super(message, cause);
    }
}
