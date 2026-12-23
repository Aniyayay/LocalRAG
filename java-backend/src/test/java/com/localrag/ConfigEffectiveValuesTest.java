package com.localrag;

import com.localrag.config.InternalAiProperties;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.web.servlet.MultipartProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.unit.DataSize;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * PHASE 3-C-4-4-FIX 配置生效回归：断言实际加载的注入值。
 *
 * <p>覆盖两项修复：内部 AI 读超时 60s；multipart 总请求上限 55MB（单文件仍为 50MB）。</p>
 */
@SpringBootTest
class ConfigEffectiveValuesTest {

    private static final Path TEMP_DB = createTempPath("test-db-3c4-fix", "localrag.db");
    private static final Path TEMP_STORAGE = createTempPath("test-docs-3c4-fix", "");

    private static Path createTempPath(String dirName, String fileName) {
        try {
            Path directory = Files.createDirectories(
                    Path.of(".tmp", dirName, UUID.randomUUID().toString()));
            return fileName.isBlank() ? directory : directory.resolve(fileName);
        } catch (IOException e) {
            throw new IllegalStateException("无法创建测试目录", e);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("localrag.database.path", () -> TEMP_DB.toString());
        registry.add("localrag.documents.storage-path", () -> TEMP_STORAGE.toString());
    }

    @Autowired
    private InternalAiProperties internalAiProperties;

    @Autowired
    private MultipartProperties multipartProperties;

    @Test
    void internalAiReadTimeoutIs60Seconds() {
        assertEquals(Duration.ofSeconds(60), internalAiProperties.readTimeout());
        assertEquals(Duration.ofSeconds(2), internalAiProperties.connectTimeout());
    }

    @Test
    void multipartRequestSizeIs55MBWhileFileSizeStays50MB() {
        assertEquals(DataSize.ofMegabytes(55), multipartProperties.getMaxRequestSize());
        assertEquals(DataSize.ofMegabytes(50), multipartProperties.getMaxFileSize());
    }
}
