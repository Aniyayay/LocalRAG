package com.localrag.client.exception;

/**
 * 内部 AI 服务返回非 2xx HTTP 响应。
 */
public class InternalAiHttpException extends InternalAiException {

    private final int statusCode;

    public InternalAiHttpException(int statusCode, String message, Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
    }

    public int getStatusCode() {
        return statusCode;
    }
}
