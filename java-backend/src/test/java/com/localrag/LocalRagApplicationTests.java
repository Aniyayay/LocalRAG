package com.localrag;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * 应用上下文加载测试：验证 Spring Boot 能够完整启动。
 * 使用独立的临时数据库文件，避免触碰正式运行数据库。
 */
@SpringBootTest
class LocalRagApplicationTests {

    private static final Path TEMP_DB = createTempDatabasePath();
    private static final Path TEMP_STORAGE = createTempStoragePath();

    private static Path createTempDatabasePath() {
        Path path = Path.of(".tmp", "test-db-3c2", UUID.randomUUID().toString(), "localrag.db");
        try {
            Files.createDirectories(path.getParent());
        } catch (IOException e) {
            throw new IllegalStateException("无法创建测试数据库目录", e);
        }
        return path;
    }

    private static Path createTempStoragePath() {
        Path path = Path.of(".tmp", "test-docs", UUID.randomUUID().toString());
        try {
            Files.createDirectories(path);
        } catch (IOException e) {
            throw new IllegalStateException("无法创建测试文档目录", e);
        }
        return path;
    }

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("localrag.database.path", () -> TEMP_DB.toString());
        registry.add("localrag.documents.storage-path", () -> TEMP_STORAGE.toString());
    }

    @Test
    void contextLoads() {
    }
}
