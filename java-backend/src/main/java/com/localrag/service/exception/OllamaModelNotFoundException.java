package com.localrag.service.exception;

/**
 * 目标模型不在 Ollama 已安装模型列表中（本应用不会自动下载模型）。
 *
 * <p>对外映射为 422 {@code MODEL_NOT_INSTALLED}。</p>
 */
public class OllamaModelNotFoundException extends RuntimeException {

    public OllamaModelNotFoundException(String message) {
        super(message);
    }
}