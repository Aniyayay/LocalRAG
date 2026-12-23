package com.localrag.client.exception;

/**
 * 建立到内部 AI 服务的 TCP 连接超时。
 */
public class InternalAiConnectTimeoutException extends InternalAiException {

    public InternalAiConnectTimeoutException(String message, Throwable cause) {
        super(message, cause);
    }
}
