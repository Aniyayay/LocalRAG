package com.localrag.service.exception;

/**
 * 配置文件持久化失败。
 *
 * <p>对外映射为 500 {@code CONFIG_PERSIST_FAILED}。是否已回滚由 {@link #isRolledBack()} 给出：
 * 回滚成功时运行时与持久化仍保持一致（旧模型），回滚失败时由
 * {@link OllamaConsistencyException} 报告不一致。</p>
 */
public class OllamaPersistenceException extends RuntimeException {

    private final boolean rolledBack;

    public OllamaPersistenceException(String message, boolean rolledBack, Throwable cause) {
        super(message, cause);
        this.rolledBack = rolledBack;
    }

    public boolean isRolledBack() {
        return rolledBack;
    }
}