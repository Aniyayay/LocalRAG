package com.localrag.service;

import org.springframework.stereotype.Component;

import java.time.Instant;

/**
 * 业务就绪状态（Java 进程内运行态，不落库）。
 *
 * <p>启动恢复流程开始前默认"未就绪"；只有全部关键恢复步骤成功后才置为就绪，
 * 业务门闸（{@link com.localrag.config.BusinessReadinessInterceptor}）依据本状态
 * 决定是否放行依赖索引的业务请求。</p>
 *
 * <p>降级语义：索引本身可用、但存在不影响索引正确性的遗留问题（例如个别
 * DELETING 文档续删失败）时，置 {@code ready=true, degraded=true}，原因保留在
 * {@link #reason()} 中并通过日志输出，避免因为一条残留记录永久关闭整个服务。</p>
 */
@Component
public class ReadinessState {

    private static final String INITIAL_REASON = "启动恢复未完成";

    private volatile boolean ready = false;
    private volatile boolean degraded = false;
    private volatile String reason = INITIAL_REASON;
    private volatile String updatedAt = Instant.now().toString();

    /** 业务是否可以正常处理依赖索引的请求。 */
    public boolean isReady() {
        return ready;
    }

    /** 是否处于"可用但存在遗留问题"的降级状态。 */
    public boolean isDegraded() {
        return degraded;
    }

    /** 当前状态说明（未就绪原因 / 降级原因 / 就绪说明）。 */
    public String reason() {
        return reason;
    }

    /** 最近一次状态变更时间（ISO-8601，供后续阶段做状态展示）。 */
    public String updatedAt() {
        return updatedAt;
    }

    public void markReady() {
        this.ready = true;
        this.degraded = false;
        this.reason = "启动恢复完成";
        this.updatedAt = Instant.now().toString();
    }

    public void markDegraded(String reason) {
        this.ready = true;
        this.degraded = true;
        this.reason = reason;
        this.updatedAt = Instant.now().toString();
    }

    public void markNotReady(String reason) {
        this.ready = false;
        this.degraded = false;
        this.reason = reason;
        this.updatedAt = Instant.now().toString();
    }
}
