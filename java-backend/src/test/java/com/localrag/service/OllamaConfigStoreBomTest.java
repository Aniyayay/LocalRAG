package com.localrag.service;

import com.localrag.config.OllamaConfigProperties;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link OllamaConfigStore} 的 UTF-8 BOM 兼容性测试（PHASE 6-E-1 修复 R-6）。
 *
 * <p>背景：PowerShell 5.1 的 {@code Set-Content -Encoding UTF8} 与部分编辑器会写入 BOM，
 * 而 {@link java.util.Properties#load(java.io.Reader)} 不把 U+FEFF 当作空白，
 * 会把首行键名读成 {@code \uFEFFlocalrag.ollama.base-url} 从而忽略该键；
 * 启动器侧（PowerShell）会剥 BOM，两侧若不统一就会出现口径分叉。</p>
 *
 * <p>覆盖：带 BOM 的配置读取、无 BOM 行为不变、{@code readPersistedModel} 兼容 BOM、
 * {@code persistModel} 保留其他键且写回不带 BOM、BOM 文件中的非法值仍被报告。</p>
 */
class OllamaConfigStoreBomTest {

    private Path configPath;
    private Map<String, String> env;

    @BeforeEach
    void setUp() throws IOException {
        Path baseDir = Files.createDirectories(Path.of(".tmp", "phase-6-e-1", "bom-tests",
                UUID.randomUUID().toString()));
        configPath = baseDir.resolve("config").resolve("localrag.properties");
        Files.createDirectories(configPath.getParent());
        env = new HashMap<>();
    }

    private OllamaConfigStore store() {
        return new OllamaConfigStore(new OllamaConfigProperties(null, null, null, null),
                configPath.toString(), env::get);
    }

    private void writeBomFile(String body) throws IOException {
        byte[] bom = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        byte[] payload = body.getBytes(StandardCharsets.UTF_8);
        byte[] all = new byte[bom.length + payload.length];
        System.arraycopy(bom, 0, all, 0, bom.length);
        System.arraycopy(payload, 0, all, bom.length, payload.length);
        Files.write(configPath, all);
    }

    @Test
    void bomPrefixedFileIsReadLikePlainOne() throws IOException {
        writeBomFile("localrag.ollama.base-url=http://127.0.0.1:11435\n"
                + "localrag.ollama.model=deepseek-r1:7b\n"
                + "localrag.ollama.proxy-mode=direct\n");
        OllamaSettings s = store().resolve();
        assertEquals("http://127.0.0.1:11435", s.baseUrl());
        assertEquals(OllamaConfigStore.SOURCE_FILE, s.baseUrlSource());
        assertEquals("deepseek-r1:7b", s.model());
        assertEquals(OllamaConfigStore.SOURCE_FILE, s.modelSource());
        assertEquals(OllamaConfigStore.PROXY_MODE_DIRECT, s.proxyMode());
        assertEquals(OllamaConfigStore.SOURCE_FILE, s.proxySource());
        assertTrue(s.valid(), "BOM 文件不应产生错误：" + s.errors());
        assertTrue(s.fileExists());
    }

    @Test
    void plainFileBehaviourUnchanged() throws IOException {
        Files.writeString(configPath, "localrag.ollama.model=qwen2.5:7b\n", StandardCharsets.UTF_8);
        OllamaSettings s = store().resolve();
        assertEquals("qwen2.5:7b", s.model());
        assertEquals(OllamaConfigStore.SOURCE_FILE, s.modelSource());
        assertEquals(OllamaConfigStore.DEFAULT_BASE_URL, s.baseUrl());
        assertEquals(OllamaConfigStore.SOURCE_DEFAULT, s.baseUrlSource());
    }

    @Test
    void readPersistedModelHandlesBom() throws IOException {
        writeBomFile("localrag.ollama.model=deepseek-r1:7b\n");
        assertEquals("deepseek-r1:7b", store().readPersistedModel());
    }

    @Test
    void persistModelPreservesOtherKeysFromBomFile() throws IOException {
        writeBomFile("localrag.ollama.base-url=http://127.0.0.1:11435\n"
                + "localrag.ollama.model=deepseek-r1:7b\n"
                + "localrag.ollama.proxy-mode=direct\n");
        OllamaConfigStore s = store();
        s.persistModel("qwen2.5:7b");
        String text = Files.readString(configPath, StandardCharsets.UTF_8);
        assertTrue(text.contains("localrag.ollama.base-url=http://127.0.0.1:11435"),
                "保存后应保留 base-url 键（BOM 不应导致旧值被丢弃）：\n" + text);
        assertTrue(text.contains("localrag.ollama.proxy-mode=direct"),
                "保存后应保留 proxy-mode 键：\n" + text);
        assertTrue(text.contains("localrag.ollama.model=qwen2.5:7b"), text);
        assertEquals("qwen2.5:7b", s.readPersistedModel());
        byte[] written = Files.readAllBytes(configPath);
        boolean hasBom = written.length >= 3
                && (written[0] & 0xFF) == 0xEF
                && (written[1] & 0xFF) == 0xBB
                && (written[2] & 0xFF) == 0xBF;
        assertFalse(hasBom, "写回的文件不应带 BOM");
    }

    @Test
    void invalidProxyModeInBomFileStillReported() throws IOException {
        writeBomFile("localrag.ollama.proxy-mode=maybe\n");
        OllamaSettings s = store().resolve();
        assertFalse(s.valid(), "非法代理模式应报错");
        assertEquals(OllamaConfigStore.PROXY_MODE_SYSTEM, s.proxyMode());
        assertEquals(OllamaConfigStore.SOURCE_DEFAULT, s.proxySource());
        assertFalse(s.errors().isEmpty());
    }
}