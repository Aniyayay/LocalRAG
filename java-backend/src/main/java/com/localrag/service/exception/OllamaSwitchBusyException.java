package com.localrag.service.exception;

/**
 * 另一个模型切换正在进行（或当前实例不支持运行时切换）。
 *
 * <p>对外映射为 409 {@code SWITCH_BUSY}；明确拒绝而不是并发交错修改配置。</p>
 */
public class OllamaSwitchBusyException extends RuntimeException {

    public OllamaSwitchBusyException(String message) {
        super(message);
    }
}