package com.localrag.client.exception;

/**
 * 无法连接内部 AI 服务（连接被拒绝、主机不可达等）。
 */
public class InternalAiConnectionException extends InternalAiException {

    public InternalAiConnectionException(String message, Throwable cause) {
        super(message, cause);
    }
}
