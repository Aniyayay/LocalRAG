package com.localrag.service.exception;

/**
 * Ollama 不可用（不可连接、超时、HTTP 错误或配置非法），因此无法完成模型切换。
 *
 * <p>对外映射为 503 {@code OLLAMA_UNAVAILABLE}。语义要点：<b>运行时模型未被改动</b>。</p>
 */
public class OllamaUnavailableException extends RuntimeException {

    public OllamaUnavailableException(String message) {
        super(message);
    }

    public OllamaUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}