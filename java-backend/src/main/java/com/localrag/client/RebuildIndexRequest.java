package com.localrag.client;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Python {@code POST /internal/index/rebuild} 的请求体。
 *
 * <p>与 Python 侧 {@code IndexRebuildRequest} 对应：仅一个字段 {@code documents}。
 * Python 对该模型使用 {@code extra="forbid"}，因此请求体不得出现其他顶层字段。</p>
 *
 * <p>空集合（{@code documents: []}）是合法请求，Python 会把索引重建为空索引，
 * 用于"数据库中没有 READY 文档"时的启动恢复场景。</p>
 *
 * @param documents 需要载入索引的文档列表（调用方负责只提供 READY 文档）
 */
public record RebuildIndexRequest(
        @JsonProperty("documents") List<RebuildDocument> documents
) {
}
