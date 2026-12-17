package com.localrag.client.exception;

/**
 * 内部 AI 服务响应无法解析（非法 JSON）或缺少必要字段。
 */
public class InternalAiInvalidResponseException extends InternalAiException {

    public InternalAiInvalidResponseException(String message) {
        super(message);
    }

    public InternalAiInvalidResponseException(String message, Throwable cause) {
        super(message, cause);
    }
}
