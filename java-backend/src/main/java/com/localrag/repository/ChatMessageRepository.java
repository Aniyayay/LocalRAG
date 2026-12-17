package com.localrag.repository;

import com.localrag.model.ChatMessageRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;

/**
 * chat_messages 表数据访问。id 由数据库自增生成。
 */
@Repository
public class ChatMessageRepository {

    private static final RowMapper<ChatMessageRecord> ROW_MAPPER = (rs, rowNum) -> new ChatMessageRecord(
            rs.getLong("id"),
            rs.getString("conversation_id"),
            rs.getString("role"),
            rs.getString("content"),
            rs.getString("sources"),
            rs.getString("created_at")
    );

    private final JdbcTemplate jdbcTemplate;

    public ChatMessageRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public long insert(ChatMessageRecord message) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO chat_messages (conversation_id, role, content, sources, created_at) "
                            + "VALUES (?, ?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS
            );
            ps.setString(1, message.conversationId());
            ps.setString(2, message.role());
            ps.setString(3, message.content());
            ps.setString(4, message.sources());
            ps.setString(5, message.createdAt());
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        if (key == null) {
            throw new IllegalStateException("无法获取 chat_messages 自增 id");
        }
        return key.longValue();
    }

    /**
     * 在同一事务中写入一对问答消息（user + assistant）。
     *
     * <p>原子性要求（PHASE 4.1-A S4）：两条消息必须同生共死，任一条写入失败
     * （例如 {@code content} 为 null 触发 NOT NULL 约束）都会回滚整个事务，
     * 不会残留"只有 user、没有 assistant"的半成品记录。</p>
     *
     * <p>失败时把 {@link org.springframework.dao.DataAccessException} 原样抛出，
     * 由业务层决定"回答照常返回 + 历史未保存"的降级语义；本层不做 catch、
     * 不做重试、不降级为部分成功。</p>
     *
     * @param userMessage      用户消息（conversationId 必须是规范化后的值）
     * @param assistantMessage 助手消息（{@code sources} 为其来源 JSON）
     */
    @Transactional
    public void insertPair(ChatMessageRecord userMessage, ChatMessageRecord assistantMessage) {
        insert(userMessage);
        insert(assistantMessage);
    }

    public List<ChatMessageRecord> findByConversationId(String conversationId) {
        return jdbcTemplate.query(
                "SELECT * FROM chat_messages WHERE conversation_id = ? ORDER BY id",
                ROW_MAPPER,
                conversationId
        );
    }
}
