package com.localrag.model;

/**
 * chat_messages 表记录：问答消息基础数据。
 *
 * <p>id 由数据库自增生成；sources 为可空的 JSON 文本（来源引用）。</p>
 */
public record ChatMessageRecord(
        Long id,
        String conversationId,
        String role,
        String content,
        String sources,
        String createdAt
) {
}
