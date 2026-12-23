package com.localrag.repository;

import com.localrag.model.ChatMessageRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S4：{@link ChatMessageRepository#insertPair} 的真实 SQLite 事务测试。
 *
 * <p>使用独立的临时数据库文件（{@code .tmp/test-db-s4/<uuid>/localrag.db}），
 * 不触碰正式运行数据库。测试类本身不加 {@code @Transactional}，因此这里的提交与
 * 回滚是数据库真实行为，而不是 Mock 出来的调用顺序。</p>
 */
@SpringBootTest
class ChatMessageRepositoryTransactionTest {

    private static final Path TEMP_DB = createTempDatabasePath();

    private static Path createTempDatabasePath() {
        Path path = Path.of(".tmp", "test-db-s4", UUID.randomUUID().toString(), "localrag.db");
        try {
            Files.createDirectories(path.getParent());
        } catch (IOException e) {
            throw new IllegalStateException("无法创建测试数据库目录", e);
        }
        return path;
    }

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("localrag.database.path", () -> TEMP_DB.toString());
    }

    @Autowired
    private ChatMessageRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanTable() {
        jdbcTemplate.update("DELETE FROM chat_messages");
    }

    private static ChatMessageRecord message(String conversationId, String role, String content, String sources) {
        return new ChatMessageRecord(null, conversationId, role, content, sources, "2026-12-09T10:00:00Z");
    }

    private int countAll() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM chat_messages", Integer.class);
        return count == null ? -1 : count;
    }

    // ---------- 正常写入 ----------

    @Test
    void insertPairWritesBothMessagesInOneTransaction() {
        repository.insertPair(
                message("conv-1", "user", "什么是 RAG？", null),
                message("conv-1", "assistant", "RAG 是检索增强生成。", "[{\"chunkId\":\"doc-1:00001\"}]"));

        List<ChatMessageRecord> stored = repository.findByConversationId("conv-1");
        assertEquals(2, stored.size());
        assertEquals("user", stored.get(0).role());
        assertEquals("什么是 RAG？", stored.get(0).content());
        assertNull(stored.get(0).sources());
        assertEquals("assistant", stored.get(1).role());
        assertEquals("RAG 是检索增强生成。", stored.get(1).content());
        assertEquals("[{\"chunkId\":\"doc-1:00001\"}]", stored.get(1).sources());
        assertEquals("conv-1", stored.get(0).conversationId());
        assertEquals("conv-1", stored.get(1).conversationId());
        // 同一事务内 id 由数据库自增生成且严格递增
        assertNotNull(stored.get(0).id());
        assertTrue(stored.get(1).id() > stored.get(0).id());
    }

    // ---------- 失败回滚 ----------

    @Test
    void firstMessageFailureLeavesNoRow() {
        // content 为 null 触发 NOT NULL 约束：第一条就失败
        DataAccessException failure = assertThrows(DataAccessException.class,
                () -> repository.insertPair(
                        message("conv-fail-1", "user", null, null),
                        message("conv-fail-1", "assistant", "回答", "[]")));

        assertNotNull(failure.getMessage());
        assertEquals(0, countAll(), "第一条消息写入失败后不得残留任何记录");
    }

    @Test
    void secondMessageFailureRollsBackTheFirstMessage() {
        // user 写入成功、assistant 因 NOT NULL 失败：必须整体回滚，不能留下半成品
        assertThrows(DataAccessException.class,
                () -> repository.insertPair(
                        message("conv-fail-2", "user", "什么是 RAG？", null),
                        message("conv-fail-2", "assistant", null, "[]")));

        assertEquals(0, countAll(), "assistant 写入失败时必须回滚已写入的 user 消息");
        assertEquals(List.of(), repository.findByConversationId("conv-fail-2"));
    }

    @Test
    void rollbackDoesNotDiscardOtherConversations() {
        repository.insertPair(
                message("conv-keep", "user", "保留问题", null),
                message("conv-keep", "assistant", "保留回答", "[]"));

        assertThrows(DataAccessException.class,
                () -> repository.insertPair(
                        message("conv-fail-3", "user", "将会回滚", null),
                        message("conv-fail-3", "assistant", null, "[]")));

        assertEquals(2, countAll(), "回滚只影响失败的那一对，不得连带删除已提交数据");
        assertEquals(2, repository.findByConversationId("conv-keep").size());
        assertEquals(List.of(), repository.findByConversationId("conv-fail-3"));
    }

    // ---------- 查询能力 ----------

    @Test
    void findByConversationIdIsolatesConversations() {
        repository.insertPair(
                message("conv-a", "user", "A 的问题", null),
                message("conv-a", "assistant", "A 的回答", "[]"));
        repository.insertPair(
                message("conv-b", "user", "B 的问题", null),
                message("conv-b", "assistant", "B 的回答", "[]"));

        List<ChatMessageRecord> a = repository.findByConversationId("conv-a");
        List<ChatMessageRecord> b = repository.findByConversationId("conv-b");

        assertEquals(2, a.size());
        assertEquals(2, b.size());
        assertEquals("A 的问题", a.get(0).content());
        assertEquals("B 的问题", b.get(0).content());
        assertEquals(List.of(), repository.findByConversationId("conv-missing"));
    }

    @Test
    void findByConversationIdOrdersByIdAscending() {
        repository.insertPair(
                message("conv-order", "user", "第一问", null),
                message("conv-order", "assistant", "第一答", "[]"));
        repository.insertPair(
                message("conv-order", "user", "第二问", null),
                message("conv-order", "assistant", "第二答", "[]"));

        List<ChatMessageRecord> stored = repository.findByConversationId("conv-order");

        assertEquals(4, stored.size());
        assertEquals("第一问", stored.get(0).content());
        assertEquals("第一答", stored.get(1).content());
        assertEquals("第二问", stored.get(2).content());
        assertEquals("第二答", stored.get(3).content());
        for (int i = 1; i < stored.size(); i++) {
            assertTrue(stored.get(i).id() > stored.get(i - 1).id(), "历史必须按 id 升序");
        }
    }
}
