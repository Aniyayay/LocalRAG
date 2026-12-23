package com.localrag.service;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 索引同步降级状态（Java 进程内运行态，不落库）。
 *
 * <p>SQLite 中的 documents.status 只表示业务生命周期；索引同步成功/失败
 * 记录在这里，用于 API 响应与详情查询中如实展示。进程重启后该状态丢失，
 * 由 PHASE 3-C-4-5 的启动重建统一恢复索引与状态。</p>
 */
@Component
public class IndexSyncState {

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    public void recordSuccess(String documentId) {
        entries.put(documentId, new Entry(true, null, Instant.now().toString()));
    }

    public void recordFailure(String documentId, String error) {
        entries.put(documentId, new Entry(false, error, Instant.now().toString()));
    }

    public Optional<Entry> find(String documentId) {
        return Optional.ofNullable(entries.get(documentId));
    }

    public void remove(String documentId) {
        entries.remove(documentId);
    }

    /**
     * 一次索引同步尝试的结果。
     */
    public record Entry(boolean synced, String error, String recordedAt) {
    }
}
