package com.localrag.service.exception;

/**
 * 问答业务参数校验失败（问题为空/超长、会话标识不合法、检索参数越界等）。
 *
 * <p>与文档相关的 {@link DocumentValidationException} 分开：问答参数错误的语义属"对话请求"，
 * 复用文档异常会造成语义混用。本异常由 {@code DocumentExceptionHandler} 统一映射为
 * HTTP 400 + {@code VALIDATION_ERROR}，响应体结构与既有错误完全一致。</p>
 *
 * <p>约定：只表达"客户端请求参数不合法"，不用于上游服务故障（那是
 * {@code InternalAiException} 体系）或服务未就绪（{@code ServiceNotReadyException}）。</p>
 */
public class ChatValidationException extends RuntimeException {

    public ChatValidationException(String message) {
        super(message);
    }
}
