package com.localrag.service.exception;

/**
 * 运行时模型与持久化配置无法恢复一致（回滚也失败）。
 *
 * <p>对外映射为 500 {@code CONSISTENCY_BROKEN}。出现该异常后，
 * {@code GET /api/ollama/status} 的 Q&amp;A READY 必须为 false 并给出原因，
 * 绝不允许把不一致的状态报告成"可用"。</p>
 */
public class OllamaConsistencyException extends RuntimeException {

    public OllamaConsistencyException(String message) {
        super(message);
    }

    public OllamaConsistencyException(String message, Throwable cause) {
        super(message, cause);
    }
}