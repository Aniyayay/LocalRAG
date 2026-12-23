package com.localrag.service.exception;

/**
 * 业务尚未就绪（启动恢复未完成或恢复失败），依赖索引的业务请求被拒绝。
 *
 * <p>由业务门闸拦截器抛出，经 {@code DocumentExceptionHandler} 统一转换为
 * HTTP 503 + {@code SERVICE_NOT_READY}，消息中携带具体原因（例如索引重建失败）。
 * 该异常只表达"暂时不可用"，不代表请求本身非法。</p>
 */
public class ServiceNotReadyException extends RuntimeException {

    public ServiceNotReadyException(String message) {
        super(message);
    }
}
