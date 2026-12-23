package com.localrag.service.exception;

/**
 * 请求的模型名不合法（为空、含空白、过长）。
 *
 * <p>对外映射为 400 {@code VALIDATION_ERROR}。</p>
 */
public class OllamaModelValidationException extends RuntimeException {

    public OllamaModelValidationException(String message) {
        super(message);
    }
}