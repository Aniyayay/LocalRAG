package com.localrag.service;

import com.localrag.config.OllamaConfigProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link OllamaConfigStore} 单元测试（PHASE 6-D-2，纯文件系统，无 Spring 上下文）。
 *
 * <p>覆盖：首次无配置文件、已有配置读取、损坏文件、字段非法、优先级（Spring &gt; env &gt; file &gt; 默认）、
 * 代理 MODE 与 ENABLED 冲突检测、原子写入、写入失败、重启后读取到持久化模型。</p>
 */
class OllamaConfigStoreTest {

    private Path baseDir;
    private Path configPath;
    private Map<String, String> env;

    @BeforeEach
    void setUp() throws IOException {
        baseDir = Files.createDirectories(Path.of(".tmp", "phase-6-d-2", "config-store",
                UUID.randomUUID().toString()));
        configPath = baseDir.resolve("config").resolve("localrag.properties");
        env = new HashMap<>();
    }

    @AfterEach
    void tearDown() {
        // 测试目录保留在 .tmp 下，便于排障；不做清理（与既有测试一致）
    }

    private OllamaConfigStore store(OllamaConfigProperties properties) {
        return new OllamaConfigStore(properties, configPath.toString(), env::get);
    }

    private static OllamaConfigProperties props(String baseUrl, String model, String proxyMode, String proxyEnabled) {
        return new OllamaConfigProperties(baseUrl, model, proxyMode, proxyEnabled);
    }

    private void writeConfigFile(String content) throws IOException {
        Files.createDirectories(configPath.getParent());
        Files.writeString(configPath, content, StandardCharsets.UTF_8);
    }

    // ---------- 1. 首次无配置文件 ----------

    @Test
    void noConfigFileFallsBackToDefaults() {
        OllamaSettings settings = store(props(null, null, null, null)).resolve();
        assertEquals(OllamaConfigStore.DEFAULT_BASE_URL, settings.baseUrl());
        assertEquals(OllamaConfigStore.DEFAULT_MODEL, settings.model());
        assertEquals(OllamaConfigStore.PROXY_MODE_SYSTEM, settings.proxyMode());
        assertEquals(OllamaConfigStore.SOURCE_DEFAULT, settings.baseUrlSource());
        assertEquals(OllamaConfigStore.SOURCE_DEFAULT, settings.modelSource());
        assertEquals(OllamaConfigStore.SOURCE_DEFAULT, settings.proxySource());
        assertTrue(settings.valid());
        assertTrue(settings.errors().isEmpty());
        assertFalse(settings.fileExists());
        assertEquals(configPath.toAbsolutePath().normalize().toString(), settings.configPath());
        assertTrue(settings.useSystemProxy());
    }

    // ---------- 2. 已有配置文件 ----------

    @Test
    void existingConfigFileIsRead() throws IOException {
        writeConfigFile("""
                localrag.ollama.base-url=http://10.1.2.3:11434/
                localrag.ollama.model=deepseek-r1:7b
                localrag.ollama.proxy-mode=direct
                """);
        OllamaSettings settings = store(props(null, null, null, null)).resolve();
        assertEquals("http://10.1.2.3:11434", settings.baseUrl());
        assertEquals("deepseek-r1:7b", settings.model());
        assertEquals(OllamaConfigStore.PROXY_MODE_DIRECT, settings.proxyMode());
        assertEquals(OllamaConfigStore.SOURCE_FILE, settings.modelSource());
        assertTrue(settings.fileExists());
        assertTrue(settings.valid());
        assertFalse(settings.useSystemProxy());
    }

    // ---------- 3. 配置文件损坏 ----------

    @Test
    void corruptConfigFileIsWarnedAndIgnored() throws IOException {
        // Properties.load 对非法 \\u 转义抛 IllegalArgumentException
        writeConfigFile("localrag.ollama.model=\\uZZZZ-broken\n");
        OllamaSettings settings = store(props(null, null, null, null)).resolve();
        assertEquals(OllamaConfigStore.DEFAULT_MODEL, settings.model());
        assertTrue(settings.fileExists());
        assertTrue(settings.valid(), "损坏的文件不算配置错误，只作为告警忽略");
        assertEquals(1, settings.warnings().size());
        assertTrue(settings.warnings().get(0).contains("配置文件无法解析"));
    }

    // ---------- 4. 字段非法 ----------

    @Test
    void invalidUrlIsReportedAndFallsBack() throws IOException {
        writeConfigFile("localrag.ollama.base-url=not-a-url\n");
        OllamaSettings settings = store(props(null, null, null, null)).resolve();
        assertEquals(OllamaConfigStore.DEFAULT_BASE_URL, settings.baseUrl());
        assertEquals(OllamaConfigStore.SOURCE_DEFAULT, settings.baseUrlSource());
        assertFalse(settings.valid());
        assertTrue(settings.errors().get(0).contains("地址非法"));
    }

    @Test
    void invalidModelIsReportedAndFallsBack() throws IOException {
        writeConfigFile("localrag.ollama.model=qwen 2.5:7b\n");
        OllamaSettings settings = store(props(null, null, null, null)).resolve();
        assertEquals(OllamaConfigStore.DEFAULT_MODEL, settings.model());
        assertFalse(settings.valid());
        assertTrue(settings.errors().get(0).contains("模型名非法"));
    }

    @Test
    void invalidProxyModeIsReportedAndFallsBack() throws IOException {
        writeConfigFile("localrag.ollama.proxy-mode=maybe\n");
        OllamaSettings settings = store(props(null, null, null, null)).resolve();
        assertEquals(OllamaConfigStore.PROXY_MODE_SYSTEM, settings.proxyMode());
        assertFalse(settings.valid());
        assertTrue(settings.errors().get(0).contains("代理配置非法"));
    }

    // ---------- 5. 优先级 ----------

    @Test
    void springPropertyBeatsEnvAndFile() throws IOException {
        writeConfigFile("localrag.ollama.model=from-file:latest\n");
        env.put(OllamaConfigStore.ENV_MODEL, "from-env:latest");
        OllamaSettings settings = store(props(null, "from-spring:latest", null, null)).resolve();
        assertEquals("from-spring:latest", settings.model());
        assertEquals(OllamaConfigStore.SOURCE_SPRING, settings.modelSource());
    }

    @Test
    void envBeatsFile() throws IOException {
        writeConfigFile("localrag.ollama.model=from-file:latest\n");
        env.put(OllamaConfigStore.ENV_MODEL, "from-env:latest");
        OllamaSettings settings = store(props(null, null, null, null)).resolve();
        assertEquals("from-env:latest", settings.model());
        assertEquals(OllamaConfigStore.SOURCE_ENV, settings.modelSource());
    }

    // ---------- 6. 代理 MODE/ENABLED 冲突 ----------

    @Test
    void conflictingEnvProxyModeAndEnabledIsReported() {
        env.put(OllamaConfigStore.ENV_PROXY_MODE, "system");
        env.put(OllamaConfigStore.ENV_PROXY_ENABLED, "false");
        OllamaSettings settings = store(props(null, null, null, null)).resolve();
        assertFalse(settings.valid());
        assertTrue(settings.errors().get(0).contains("自相矛盾"));
        assertEquals(OllamaConfigStore.PROXY_MODE_SYSTEM, settings.proxyMode(), "冲突时回退默认而不是静默选一个");
    }

    @Test
    void conflictingSpringProxyIsReported() {
        OllamaSettings settings = store(props(null, null, "direct", "true")).resolve();
        assertFalse(settings.valid());
        assertTrue(settings.errors().get(0).contains("自相矛盾"));
    }

    @Test
    void proxyEnabledAloneIsAccepted() {
        env.put(OllamaConfigStore.ENV_PROXY_ENABLED, "false");
        OllamaSettings settings = store(props(null, null, null, null)).resolve();
        assertTrue(settings.valid());
        assertEquals(OllamaConfigStore.PROXY_MODE_DIRECT, settings.proxyMode());
        assertEquals(OllamaConfigStore.SOURCE_ENV, settings.proxySource());
    }

    // ---------- 7. 原子写入 ----------

    @Test
    void persistModelCreatesFileAndPreservesOtherKeys() throws IOException {
        writeConfigFile("localrag.ollama.base-url=http://127.0.0.1:11434\ncustom.key=keep-me\n");
        OllamaConfigStore store = store(props(null, null, null, null));
        store.persistModel("deepseek-r1:7b");

        String content = Files.readString(configPath, StandardCharsets.UTF_8);
        assertTrue(content.contains("localrag.ollama.model=deepseek-r1:7b"));
        assertTrue(content.contains("custom.key=keep-me"), "其他键必须保留");
        assertTrue(content.contains("localrag.ollama.base-url=http://127.0.0.1:11434"));
        assertEquals("deepseek-r1:7b", store.readPersistedModel());
        // 不应残留临时文件
        try (var stream = Files.list(configPath.getParent())) {
            assertTrue(stream.noneMatch(path -> path.getFileName().toString().endsWith(".tmp")));
        }
    }

    @Test
    void persistModelCreatesMissingParentDirectories() throws IOException {
        OllamaConfigStore store = store(props(null, null, null, null));
        assertFalse(Files.exists(configPath.getParent()));
        store.persistModel("qwen2.5:7b");
        assertTrue(Files.exists(configPath));
    }

    @Test
    void persistModelRejectsInvalidModel() {
        OllamaConfigStore store = store(props(null, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> store.persistModel("  "));
        assertThrows(IllegalArgumentException.class, () -> store.persistModel("has space"));
    }

    // ---------- 8. 写入失败 ----------

    @Test
    void persistModelFailsWhenParentIsAFile() throws IOException {
        Path blockingParent = baseDir.resolve("blocked");
        Files.writeString(blockingParent, "not a directory", StandardCharsets.UTF_8);
        OllamaConfigStore store = new OllamaConfigStore(props(null, null, null, null),
                blockingParent.resolve("localrag.properties").toString(), env::get);
        assertThrows(IOException.class, () -> store.persistModel("deepseek-r1:7b"));
    }

    // ---------- 9. 重启后读取到持久化模型 ----------

    @Test
    void restartedStoreSeesPersistedModel() throws IOException {
        OllamaConfigStore first = store(props(null, null, null, null));
        first.persistModel("deepseek-r1:7b");
        // 模拟进程重启：全新的 store 实例（相同的路径与环境）
        OllamaSettings settings = store(props(null, null, null, null)).resolve();
        assertEquals("deepseek-r1:7b", settings.model());
        assertEquals(OllamaConfigStore.SOURCE_FILE, settings.modelSource());
        assertTrue(settings.fileExists());
    }

    @Test
    void readPersistedModelReturnsNullWhenFileAbsent() {
        assertNull(store(props(null, null, null, null)).readPersistedModel());
    }

    // ---------- 10. 归一化函数 ----------

    @Test
    void normalizeBaseUrlHandlesCommonCases() {
        assertEquals("http://host:11434", OllamaConfigStore.normalizeBaseUrl(" http://host:11434/ "));
        assertEquals("https://host/path", OllamaConfigStore.normalizeBaseUrl("https://host/path/"));
        assertThrows(IllegalArgumentException.class, () -> OllamaConfigStore.normalizeBaseUrl("host:11434"));
        assertThrows(IllegalArgumentException.class, () -> OllamaConfigStore.normalizeBaseUrl("http://"));
        assertThrows(IllegalArgumentException.class, () -> OllamaConfigStore.normalizeBaseUrl("http://a b"));
    }

    @Test
    void normalizeProxyModeAcceptsAliases() {
        assertEquals(OllamaConfigStore.PROXY_MODE_SYSTEM, OllamaConfigStore.normalizeProxyMode("SYSTEM"));
        assertEquals(OllamaConfigStore.PROXY_MODE_DIRECT, OllamaConfigStore.normalizeProxyMode("direct"));
        assertEquals(OllamaConfigStore.PROXY_MODE_SYSTEM, OllamaConfigStore.normalizeProxyMode("true"));
        assertEquals(OllamaConfigStore.PROXY_MODE_DIRECT, OllamaConfigStore.normalizeProxyMode("0"));
        assertThrows(IllegalArgumentException.class, () -> OllamaConfigStore.normalizeProxyMode("maybe"));
    }
}
