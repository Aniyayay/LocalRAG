package com.localrag.service;

import com.localrag.config.OllamaConfigProperties;
import com.localrag.service.exception.OllamaConsistencyException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.function.Function;

/**
 * Ollama 配置的唯一读取/写入入口（PHASE 6-D-2）。
 *
 * <p><b>职责</b>：解析生效配置（Spring 显式属性 → 环境变量 → 配置文件 → 内置默认值）、
 * 校验非法项、并以原子方式持久化模型选择。</p>
 *
 * <p><b>边界</b>：</p>
 * <ul>
 *   <li>Java 是本配置文件的<b>唯一写入者</b>（启动器只读，见 PHASE 6-D-4）；</li>
 *   <li>配置<b>不</b>写入 SQLite，不新增表或字段，不做数据库迁移；</li>
 *   <li>不修改 Ollama 自身配置、不修改系统代理；</li>
 *   <li>非法项<b>不</b>静默生效：生效值回退默认并在 {@link OllamaSettings#errors()} 中说明，
 *       绝不"悄悄换成另一种模式"。</li>
 * </ul>
 *
 * <p><b>配置优先级</b>（逐字段独立判定）：Spring 属性（{@code localrag.ollama.*}，含命令行
 * {@code --localrag.ollama.model=...}） &gt; 环境变量（{@code LOCALRAG_OLLAMA_*}，由启动器注入）
 * &gt; 配置文件 &gt; 内置默认值。环境变量优先级高于配置文件，是与 PHASE 6-D-1（Python 侧
 * 环境变量优先）保持一致的结果；实际运行时启动器会"读配置文件 → 注入同名环境变量"，
 * 两者不会冲突。</p>
 *
 * <p><b>原子写入</b>：先写同目录临时文件，再 {@code ATOMIC_MOVE} 覆盖目标；
 * 不支持原子移动时退化为 {@code REPLACE_EXISTING}。写入前会保留文件中的其他键，
 * 仅更新模型键，避免覆盖用户在文件中手工维护的其他配置。</p>
 */
@Service
public class OllamaConfigStore {

    public static final String DEFAULT_BASE_URL = "http://127.0.0.1:11434";
    public static final String DEFAULT_MODEL = "qwen2.5:7b";

    public static final String PROXY_MODE_SYSTEM = "system";
    public static final String PROXY_MODE_DIRECT = "direct";

    public static final String ENV_BASE_URL = "LOCALRAG_OLLAMA_BASE_URL";
    public static final String ENV_MODEL = "LOCALRAG_OLLAMA_MODEL";
    public static final String ENV_PROXY_MODE = "LOCALRAG_OLLAMA_PROXY_MODE";
    public static final String ENV_PROXY_ENABLED = "LOCALRAG_OLLAMA_PROXY_ENABLED";

    public static final String KEY_BASE_URL = "localrag.ollama.base-url";
    public static final String KEY_MODEL = "localrag.ollama.model";
    public static final String KEY_PROXY_MODE = "localrag.ollama.proxy-mode";

    public static final String SOURCE_SPRING = "spring";
    public static final String SOURCE_ENV = "env";
    public static final String SOURCE_FILE = "file";
    public static final String SOURCE_DEFAULT = "default";

    private static final int MAX_MODEL_LENGTH = 200;

    private final OllamaConfigProperties properties;
    private final Function<String, String> env;
    private final Path configPath;

    @Autowired
    public OllamaConfigStore(OllamaConfigProperties properties,
                             @Value("${localrag.config.path:}") String configuredPath) {
        this(properties, configuredPath, System::getenv);
    }

    /** 供单元测试注入环境变量来源（Spring 场景使用上面的主构造器）。 */
    OllamaConfigStore(OllamaConfigProperties properties, String configuredPath, Function<String, String> env) {
        this.properties = properties == null ? emptyProperties() : properties;
        this.env = env == null ? System::getenv : env;
        this.configPath = resolveConfigPath(configuredPath);
    }

    /** 配置文件绝对路径。 */
    public Path configPath() {
        return configPath;
    }

    /**
     * 计算生效配置快照（每次调用都重新读取配置文件，保证"文件即事实"）。
     */
    public OllamaSettings resolve() {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        FileSnapshot snapshot = readFileSnapshot(warnings);
        Map<String, String> fileValues = snapshot.values();

        // ---- 地址 ----
        Field baseUrl = pick(OllamaConfigProperties::baseUrl, ENV_BASE_URL, KEY_BASE_URL,
                fileValues, DEFAULT_BASE_URL, "地址");
        String effectiveBaseUrl = baseUrl.value();
        String baseUrlSource = baseUrl.source();
        if (baseUrl.value() != null && baseUrl.explicit()) {
            try {
                effectiveBaseUrl = normalizeBaseUrl(baseUrl.value());
            } catch (IllegalArgumentException ex) {
                errors.add("Ollama 地址非法（来源 " + baseUrlSource + "）：" + ex.getMessage());
                effectiveBaseUrl = DEFAULT_BASE_URL;
                baseUrlSource = SOURCE_DEFAULT;
            }
        }

        // ---- 模型 ----
        Field model = pick(OllamaConfigProperties::model, ENV_MODEL, KEY_MODEL,
                fileValues, DEFAULT_MODEL, "模型名");
        String effectiveModel = model.value();
        String modelSource = model.source();
        if (model.value() != null && model.explicit()) {
            try {
                effectiveModel = normalizeModel(model.value());
            } catch (IllegalArgumentException ex) {
                errors.add("Ollama 模型名非法（来源 " + modelSource + "）：" + ex.getMessage());
                effectiveModel = DEFAULT_MODEL;
                modelSource = SOURCE_DEFAULT;
            }
        }

        // ---- 代理模式（四层来源 + 同层冲突检测）----
        ProxyResolution proxy = resolveProxy(fileValues, errors);

        return new OllamaSettings(
                effectiveBaseUrl,
                effectiveModel,
                proxy.mode(),
                baseUrlSource,
                modelSource,
                proxy.source(),
                errors,
                warnings,
                configPath.toString(),
                snapshot.exists());
    }

    /**
     * 以原子方式持久化模型选择（仅更新模型键，保留文件中其他键）。
     *
     * <p>失败时抛 {@link IOException}（调用方负责回滚运行时模型并给出明确错误）。</p>
     */
    public void persistModel(String model) throws IOException {
        String normalized = normalizeModel(model);
        Path parent = configPath.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        Properties propertiesToWrite = new Properties();
        if (Files.exists(configPath)) {
            try {
                propertiesToWrite.load(new StringReader(readConfigText()));
            } catch (IOException | IllegalArgumentException ignored) {
                // 文件损坏：以最小可用内容覆盖（模型键）+ 调用方可从 resolve() 的 warnings 看到损坏提示
                propertiesToWrite = new Properties();
            }
        }
        propertiesToWrite.setProperty(KEY_MODEL, normalized);

        Path temp = Files.createTempFile(parent != null ? parent : configPath.toAbsolutePath().getParent(),
                "localrag-config-", ".tmp");
        try {
            // 以"扁平 key=value"写入，不使用 Properties.store：
            // store 会把值里的冒号转义成 "\:"（例如 model=qwen2.5\:7b），
            // 而本文件还要被启动器（PHASE 6-D-4，PowerShell）按行读取，
            // 转义会让简单解析器读出错误的值。本项目的值域（URL / 模型名 / system|direct）
            // 不含换行或反斜杠，因此扁平写入既安全又便于跨语言读取。
            String content = renderFlat(propertiesToWrite);
            Files.writeString(temp, content, StandardCharsets.UTF_8);
            try {
                Files.move(temp, configPath,
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, configPath, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            try {
                Files.deleteIfExists(temp);
            } catch (IOException ignored) {
                // 临时文件清理失败不影响结果（目标文件已写入或失败已抛出）
            }
        }
    }

    /**
     * 渲染为扁平的 {@code key=value} 文本（键按字典序，便于人工阅读与逐行解析）。
     *
     * @throws IllegalStateException 值中包含换行等无法用扁平格式表达的字符
     */
    private static String renderFlat(Properties properties) {
        List<String> keys = new ArrayList<>(properties.stringPropertyNames());
        keys.sort(String::compareTo);
        StringBuilder builder = new StringBuilder();
        builder.append("# LocalRAG config (PHASE 6-D-2). Ollama model choice is persisted here.\n");
        builder.append("# 本文件由 LocalRAG 后端写入；启动器只读；请勿在应用运行时手工改模型键。\n");
        for (String key : keys) {
            String value = properties.getProperty(key, "");
            if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
                throw new IllegalStateException("配置值不能包含换行符：" + key);
            }
            builder.append(key).append('=').append(value).append('\n');
        }
        return builder.toString();
    }

    /**
     * 从磁盘重新读取模型键（用于"事后核验"，返回 {@code null} 表示文件中没有该键）。
     */
    public String readPersistedModel() {
        if (!Files.exists(configPath)) {
            return null;
        }
        Properties propertiesRead = new Properties();
        try {
            propertiesRead.load(new StringReader(readConfigText()));
        } catch (IOException | IllegalArgumentException ex) {
            throw new OllamaConsistencyException(
                    "无法读取配置文件以核验持久化结果：" + configPath + "（" + ex.getMessage() + "）", ex);
        }
        String value = propertiesRead.getProperty(KEY_MODEL);
        return value == null ? null : value.trim();
    }

    // ------------------------------------------------------------------
    // 内部实现
    // ------------------------------------------------------------------

    /**
     * 读取配置文件全文并剥掉 UTF-8 BOM（PHASE 6-E-1 修复 R-6）。
     *
     * <p>PowerShell 5.1 的 {@code Set-Content -Encoding UTF8} 与部分编辑器会写入 BOM，
     * 而 {@link Properties#load(java.io.Reader)} 不把 U+FEFF 当作空白，会把首行键名读成
     * {@code \uFEFFlocalrag.ollama.base-url} 从而忽略该键；启动器侧（PowerShell）会剥 BOM，
     * 两侧若不统一就会出现"启动器读到了、Java 没读到"的口径分叉。</p>
     */
    private String readConfigText() throws IOException {
        String text = Files.readString(configPath, StandardCharsets.UTF_8);
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            return text.substring(1);
        }
        return text;
    }

    private record FileSnapshot(Map<String, String> values, boolean exists) {
    }

    private FileSnapshot readFileSnapshot(List<String> warnings) {
        Map<String, String> values = new LinkedHashMap<>();
        if (!Files.exists(configPath)) {
            return new FileSnapshot(values, false);
        }
        Properties propertiesRead = new Properties();
        try {
            propertiesRead.load(new StringReader(readConfigText()));
        } catch (IOException | IllegalArgumentException ex) {
            warnings.add("配置文件无法解析，已忽略其内容：" + configPath + "（" + ex.getMessage() + "）");
            return new FileSnapshot(values, true);
        }
        for (String key : List.of(KEY_BASE_URL, KEY_MODEL, KEY_PROXY_MODE)) {
            String value = propertiesRead.getProperty(key);
            if (value != null && !value.isBlank()) {
                values.put(key, value.trim());
            }
        }
        return new FileSnapshot(values, true);
    }

    private record Field(String value, String source, boolean explicit) {
    }

    /** 按 Spring → 环境变量 → 文件 的顺序取第一个非空白值；都没有则用默认值。 */
    private Field pick(Function<OllamaConfigProperties, String> springGetter,
                       String envName,
                       String fileKey,
                       Map<String, String> fileValues,
                       String fallback,
                       String label) {
        String springValue = springGetter.apply(properties);
        if (isPresent(springValue)) {
            return new Field(springValue.trim(), SOURCE_SPRING, true);
        }
        String envValue = env.apply(envName);
        if (isPresent(envValue)) {
            return new Field(envValue.trim(), SOURCE_ENV, true);
        }
        String fileValue = fileValues.get(fileKey);
        if (isPresent(fileValue)) {
            return new Field(fileValue.trim(), SOURCE_FILE, true);
        }
        return new Field(fallback, SOURCE_DEFAULT, false);
    }

    private record ProxyResolution(String mode, String source) {
    }

    /**
     * 代理模式解析：同一层里同时给出 {@code MODE} 与 {@code ENABLED} 且互相矛盾时，
     * 记为错误（不静默选择其中一个），生效值回退默认 {@code system}。
     */
    private ProxyResolution resolveProxy(Map<String, String> fileValues, List<String> errors) {
        // 第 1 层：Spring 属性
        ProxyResolution springLevel = resolveProxyLevel(
                properties.proxyMode(), properties.proxyEnabled(), SOURCE_SPRING, errors);
        if (springLevel != null) {
            return springLevel;
        }
        // 第 2 层：环境变量
        ProxyResolution envLevel = resolveProxyLevel(
                env.apply(ENV_PROXY_MODE), env.apply(ENV_PROXY_ENABLED), SOURCE_ENV, errors);
        if (envLevel != null) {
            return envLevel;
        }
        // 第 3 层：配置文件（只有 mode 键）
        String fileMode = fileValues.get(KEY_PROXY_MODE);
        if (isPresent(fileMode)) {
            try {
                return new ProxyResolution(normalizeProxyMode(fileMode), SOURCE_FILE);
            } catch (IllegalArgumentException ex) {
                errors.add("Ollama 代理配置非法（来源 " + SOURCE_FILE + "）：" + ex.getMessage());
                return new ProxyResolution(PROXY_MODE_SYSTEM, SOURCE_DEFAULT);
            }
        }
        // 第 4 层：默认
        return new ProxyResolution(PROXY_MODE_SYSTEM, SOURCE_DEFAULT);
    }

    private ProxyResolution resolveProxyLevel(String modeValue, String enabledValue,
                                              String source, List<String> errors) {
        boolean hasMode = isPresent(modeValue);
        boolean hasEnabled = isPresent(enabledValue);
        if (!hasMode && !hasEnabled) {
            return null;
        }
        String fromMode = null;
        String fromEnabled = null;
        try {
            if (hasMode) {
                fromMode = normalizeProxyMode(modeValue);
            }
        } catch (IllegalArgumentException ex) {
            errors.add("Ollama 代理配置非法（来源 " + source + "，"
                    + (SOURCE_ENV.equals(source) ? ENV_PROXY_MODE : "localrag.ollama.proxy-mode") + "）："
                    + ex.getMessage());
            return new ProxyResolution(PROXY_MODE_SYSTEM, SOURCE_DEFAULT);
        }
        try {
            if (hasEnabled) {
                fromEnabled = normalizeProxyEnabled(enabledValue);
            }
        } catch (IllegalArgumentException ex) {
            errors.add("Ollama 代理开关非法（来源 " + source + "，"
                    + (SOURCE_ENV.equals(source) ? ENV_PROXY_ENABLED : "localrag.ollama.proxy-enabled") + "）："
                    + ex.getMessage());
            return new ProxyResolution(PROXY_MODE_SYSTEM, SOURCE_DEFAULT);
        }
        if (fromMode != null && fromEnabled != null && !fromMode.equals(fromEnabled)) {
            errors.add("Ollama 代理配置自相矛盾（来源 " + source + "）：MODE=" + fromMode
                    + " 与 ENABLED=" + fromEnabled + " 不一致，请只配置其中一个");
            return new ProxyResolution(PROXY_MODE_SYSTEM, SOURCE_DEFAULT);
        }
        return new ProxyResolution(fromMode != null ? fromMode : fromEnabled, source);
    }

    // ---- 校验与归一化（包内可见，便于单元测试）----

    static String normalizeBaseUrl(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("地址不能为空");
        }
        if (value.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("地址不能包含空白字符");
        }
        String lower = value.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            throw new IllegalArgumentException("地址必须以 http:// 或 https:// 开头");
        }
        int schemeIndex = value.indexOf("://");
        String rest = value.substring(schemeIndex + 3);
        int slash = rest.indexOf('/');
        String authority = slash >= 0 ? rest.substring(0, slash) : rest;
        if (authority.isEmpty() || authority.equals(":")) {
            throw new IllegalArgumentException("地址缺少主机名");
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        return value;
    }

    static String normalizeModel(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("模型名不能为空");
        }
        if (value.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException("模型名不能包含空白字符");
        }
        if (value.length() > MAX_MODEL_LENGTH) {
            throw new IllegalArgumentException("模型名长度不能超过 " + MAX_MODEL_LENGTH + " 个字符");
        }
        return value;
    }

    static String normalizeProxyMode(String raw) {
        String token = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        switch (token) {
            case PROXY_MODE_SYSTEM:
            case "proxy":
            case "auto":
                return PROXY_MODE_SYSTEM;
            case PROXY_MODE_DIRECT:
            case "none":
            case "bypass":
                return PROXY_MODE_DIRECT;
            case "":
                throw new IllegalArgumentException("代理模式不能为空");
            default:
                return normalizeProxyEnabled(token);
        }
    }

    static String normalizeProxyEnabled(String raw) {
        String token = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        switch (token) {
            case "true":
            case "1":
            case "yes":
            case "on":
                return PROXY_MODE_SYSTEM;
            case "false":
            case "0":
            case "no":
            case "off":
                return PROXY_MODE_DIRECT;
            case "":
                throw new IllegalArgumentException("代理开关不能为空");
            default:
                throw new IllegalArgumentException("代理配置只能是 system/direct 或 true/false，实际为：" + raw);
        }
    }

    private static boolean isPresent(String value) {
        return value != null && !value.isBlank();
    }

    private static Path resolveConfigPath(String configuredPath) {
        if (isPresent(configuredPath)) {
            return Path.of(configuredPath.trim()).toAbsolutePath().normalize();
        }
        String userDir = System.getProperty("user.dir");
        return Path.of(userDir, "config", "localrag.properties").toAbsolutePath().normalize();
    }

    private static OllamaConfigProperties emptyProperties() {
        return new OllamaConfigProperties(null, null, null, null);
    }
}
