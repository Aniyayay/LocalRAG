package com.localrag.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * 测试用 Mock Python 内部服务（JDK HttpServer）。
 *
 * <p>支持 /internal/documents/process（multipart 解析并回显 document_id 对应的
 * Chunk JSON）、/internal/index/documents（POST upsert / DELETE 删除）、
 * /internal/index/rebuild（POST 全量重建，记录请求体）、
 * /internal/rag/answer（POST 问答，记录请求体）与 /internal/health。
 * 各接口的状态码与响应体可逐测试调整。</p>
 *
 * <p>注意：{@code /internal/rag/answer} 只是 Java 侧 HTTP 契约的桩，
 * <b>不</b>模拟真实的检索 / 生成逻辑（真实 Python 实现属 PHASE 4.2）。</p>
 */
public final class MockPythonServer implements AutoCloseable {

    /**
     * {@code /internal/rag/answer} 的默认应答：字段形状与 S1 冻结的 Python 契约一致
     * （{@code answer / refused / model / sources / retrieval}，来源为 snake_case 且字段齐全）。
     */
    public static final String DEFAULT_RAG_ANSWER_JSON = "{\"answer\":\"检索增强生成（RAG）是先从知识库检索相关资料，"
            + "再把资料作为上下文交给模型生成回答的方法。\",\"refused\":false,\"model\":\"qwen2.5:7b\","
            + "\"sources\":[{\"chunk_id\":\"doc-1:00001\",\"document_id\":\"doc-1\",\"source_file\":\"rag.txt\","
            + "\"source_type\":\"txt\",\"page_number\":1,\"chunk_index\":0,\"start_offset\":0,\"end_offset\":356,"
            + "\"score\":0.253,\"snippet\":\"检索增强生成（RAG）\"}],"
            + "\"retrieval\":{\"top_k\":5,\"candidate_k\":20,\"hits\":1}}";


    private final HttpServer server;
    private final int port;

    public volatile int processStatus = 200;
    public volatile Function<String, String> processBodyBuilder = id -> PythonFixtures.documentJson(id, 2);
    public volatile int indexStatus = 200;
    public volatile String indexBody = PythonFixtures.indexResponseJson();
    public volatile int deleteStatus = 200;
    public volatile String deleteBody = "{\"deleted\":true}";
    public volatile int rebuildStatus = 200;
    public volatile String rebuildBody = PythonFixtures.rebuildResponseJson(0, 0);
    public volatile int indexStatusQueryStatus = 200;
    public volatile String indexStatusQueryBody = PythonFixtures.indexStatusJson(0, 0, true, true);
    /** /internal/rag/answer 的状态码（200 表示成功；非 2xx 用于验证 Java 侧错误映射）。 */
    public volatile int ragAnswerStatus = 200;
    /** /internal/rag/answer 的响应体（可设为空串、非法 JSON 或缺字段 JSON）。 */
    public volatile String ragAnswerBody = DEFAULT_RAG_ANSWER_JSON;
    /** /internal/rag/answer 的人为延迟（毫秒），用于在 HTTP 层真实触发读超时。 */
    public volatile long ragAnswerDelayMs = 0;

    // ---------- PHASE 6-D-2：Ollama 相关接口（状态 / 预检查 / 模型切换）----------

    /** {@code /internal/health} 的响应体（默认 {@code {"status":"ok"}}）。 */
    public volatile String healthBody = "{\"status\":\"ok\"}";

    /** Ollama 状态：REACHABLE / UNREACHABLE / UNKNOWN。 */
    public volatile String ollamaState = "REACHABLE";
    /** Python 运行时当前模型（切换成功后会同步更新，便于验证"切换后状态一致"）。 */
    public volatile String ollamaCurrentModel = "qwen2.5:7b";
    /** 已安装模型列表。 */
    public volatile List<String> ollamaInstalledModels =
            new CopyOnWriteArrayList<>(List.of("qwen2.5:7b", "deepseek-r1:7b"));
    /** 为 true 时 {@code /api/tags} 读取失败（状态中 models=null）。 */
    public volatile boolean ollamaTagsFailed = false;
    /** 为 true 时 {@code /api/show} 预检查失败。 */
    public volatile boolean ollamaShowFailed = false;
    /** 为 true 时把 show 失败归因为"该版本不支持 /api/show"（showSupported=false）。 */
    public volatile boolean ollamaShowUnsupported = false;
    /** 非 null 时直接覆盖状态中的 reachable 字段。 */
    public volatile Boolean ollamaReachableOverride = null;
    public volatile String ollamaStatusReason;
    public volatile String ollamaStatusErrorKind;
    /** 非 null 时直接作为 {@code /internal/ollama/status} 的响应体（用于构造畸形响应）。 */
    public volatile String ollamaStatusBodyOverride = null;
    /** 非 null 时直接作为 {@code /internal/ollama/precheck} 的响应体。 */
    public volatile String ollamaPrecheckBodyOverride = null;
    /** {@code PUT /internal/ollama/model} 的按模型策略（null 表示统一 200 并更新运行时模型）。 */
    public volatile ModelSwitchPolicy ollamaModelPolicy = null;
    /** 统一失败状态码（ollamaModelPolicy 为 null 时生效；200 表示成功）。 */
    public volatile int ollamaModelStatus = 200;
    /** 统一失败响应体。 */
    public volatile String ollamaModelErrorBody = "{\"detail\":\"目标模型未安装\",\"error\":\"HTTP_ERROR\"}";

    /** 收到的模型切换请求中的 model 字段（按到达顺序）。 */
    public final List<String> ollamaModelRequests = new CopyOnWriteArrayList<>();
    /** 状态接口被查询次数。 */
    public final AtomicInteger ollamaStatusQueries = new AtomicInteger();
    /** 预检查接口被查询次数。 */
    public final AtomicInteger ollamaPrecheckQueries = new AtomicInteger();

    /** 模型切换接口的按模型策略。 */
    @FunctionalInterface
    public interface ModelSwitchPolicy {
        ModelSwitchReply decide(String model);
    }

    /** 模型切换接口的应答。 */
    public record ModelSwitchReply(int status, String body) {
    }

    public volatile String lastMultipartBody = "";
    public volatile String lastDocumentId;
    public volatile String lastFileName;
    public volatile byte[] lastFileBytes;
    public volatile String lastIndexJson = "";
    public volatile String lastRebuildJson = "";
    public volatile String lastRagAnswerJson = "";
    public final List<String> deletedDocumentIds = new CopyOnWriteArrayList<>();
    /** /internal/index/rebuild 被调用的次数（用于验证"一次启动只重建一次"）。 */
    public final AtomicInteger rebuildRequests = new AtomicInteger();
    /** /internal/index/status 被查询的次数（用于验证状态接口确实读取了 Python）。 */
    public final AtomicInteger indexStatusQueries = new AtomicInteger();
    /** /internal/rag/answer 被调用的次数（用于验证"校验失败不调用 Python"）。 */
    public final AtomicInteger ragAnswerRequests = new AtomicInteger();

    public MockPythonServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/documents/process", this::handleProcess);
        server.createContext("/internal/index/documents", this::handleIndex);
        server.createContext("/internal/index/rebuild", this::handleRebuild);
        server.createContext("/internal/index/status", this::handleIndexStatus);
        server.createContext("/internal/rag/answer", this::handleRagAnswer);
        server.createContext("/internal/ollama/status", this::handleOllamaStatus);
        server.createContext("/internal/ollama/precheck", this::handleOllamaPrecheck);
        server.createContext("/internal/ollama/model", this::handleOllamaModel);
        server.createContext("/internal/health", exchange -> respond(exchange, 200, healthBody));
        server.start();
        this.port = server.getAddress().getPort();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + port;
    }

    public void reset() {
        processStatus = 200;
        processBodyBuilder = id -> PythonFixtures.documentJson(id, 2);
        indexStatus = 200;
        indexBody = PythonFixtures.indexResponseJson();
        deleteStatus = 200;
        deleteBody = "{\"deleted\":true}";
        rebuildStatus = 200;
        rebuildBody = PythonFixtures.rebuildResponseJson(0, 0);
        indexStatusQueryStatus = 200;
        indexStatusQueryBody = PythonFixtures.indexStatusJson(0, 0, true, true);
        ragAnswerStatus = 200;
        ragAnswerBody = DEFAULT_RAG_ANSWER_JSON;
        ragAnswerDelayMs = 0;
        lastMultipartBody = "";
        lastDocumentId = null;
        lastFileName = null;
        lastFileBytes = null;
        lastIndexJson = "";
        lastRebuildJson = "";
        lastRagAnswerJson = "";
        deletedDocumentIds.clear();
        rebuildRequests.set(0);
        indexStatusQueries.set(0);
        ragAnswerRequests.set(0);
        // PHASE 6-D-2：Ollama 相关状态复位
        healthBody = "{\"status\":\"ok\"}";
        ollamaState = "REACHABLE";
        ollamaCurrentModel = "qwen2.5:7b";
        ollamaInstalledModels = new CopyOnWriteArrayList<>(List.of("qwen2.5:7b", "deepseek-r1:7b"));
        ollamaTagsFailed = false;
        ollamaShowFailed = false;
        ollamaShowUnsupported = false;
        ollamaReachableOverride = null;
        ollamaStatusReason = null;
        ollamaStatusErrorKind = null;
        ollamaStatusBodyOverride = null;
        ollamaPrecheckBodyOverride = null;
        ollamaModelPolicy = null;
        ollamaModelStatus = 200;
        ollamaModelErrorBody = "{\"detail\":\"目标模型未安装\",\"error\":\"HTTP_ERROR\"}";
        ollamaModelRequests.clear();
        ollamaStatusQueries.set(0);
        ollamaPrecheckQueries.set(0);
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private void handleProcess(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1);
        lastMultipartBody = body;
        parseMultipart(body);
        respond(exchange, processStatus, processBodyBuilder.apply(lastDocumentId));
    }

    private void handleIndex(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        if ("DELETE".equals(exchange.getRequestMethod())) {
            String documentId = path.substring(path.lastIndexOf('/') + 1);
            deletedDocumentIds.add(documentId);
            respond(exchange, deleteStatus, deleteBody);
            return;
        }
        lastIndexJson = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        respond(exchange, indexStatus, indexBody);
    }

    /**
     * 处理 POST /internal/index/rebuild：记录请求体并按 rebuildStatus / rebuildBody 应答。
     *
     * <p>仅用于验证 Java 侧发出请求的形状与错误处理，不模拟 Python 的真实重建逻辑。</p>
     */
    private void handleRebuild(HttpExchange exchange) throws IOException {
        rebuildRequests.incrementAndGet();
        lastRebuildJson = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        respond(exchange, rebuildStatus, rebuildBody);
    }

    /**
     * 处理 GET /internal/index/status：按 indexStatusQueryStatus / indexStatusQueryBody 应答。
     *
     * <p>仅用于验证 Java 侧状态查询与失败隔离，不模拟 Python 的真实索引状态。</p>
     */
    private void handleIndexStatus(HttpExchange exchange) throws IOException {
        indexStatusQueries.incrementAndGet();
        respond(exchange, indexStatusQueryStatus, indexStatusQueryBody);
    }

    /**
     * 处理 POST /internal/rag/answer：记录请求体，按 ragAnswerDelayMs 人为延迟后
     * 以 ragAnswerStatus / ragAnswerBody 应答。
     *
     * <p>仅用于验证 Java 侧的请求形状、响应映射与错误/超时处理，不模拟真实 RAG 行为。</p>
     */
    private void handleRagAnswer(HttpExchange exchange) throws IOException {
        ragAnswerRequests.incrementAndGet();
        lastRagAnswerJson = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        if (ragAnswerDelayMs > 0) {
            try {
                Thread.sleep(ragAnswerDelayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        respond(exchange, ragAnswerStatus, ragAnswerBody);
    }

    private void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    // ------------------------------------------------------------------
    // PHASE 6-D-2：Ollama 三个内部接口的桩实现
    // ------------------------------------------------------------------

    /** {@code GET /internal/ollama/status}：按当前字段拼装状态 JSON（可整体覆盖）。 */
    private void handleOllamaStatus(HttpExchange exchange) throws IOException {
        ollamaStatusQueries.incrementAndGet();
        String body = ollamaStatusBodyOverride != null ? ollamaStatusBodyOverride : buildOllamaStatusJson();
        respond(exchange, 200, body);
    }

    /** {@code GET /internal/ollama/precheck}：四项检查由当前字段推导（可整体覆盖）。 */
    private void handleOllamaPrecheck(HttpExchange exchange) throws IOException {
        ollamaPrecheckQueries.incrementAndGet();
        String body = ollamaPrecheckBodyOverride != null ? ollamaPrecheckBodyOverride : buildOllamaPrecheckJson();
        respond(exchange, 200, body);
    }

    /** {@code PUT /internal/ollama/model}：记录请求模型，按策略应答；成功时更新运行时模型。 */
    private void handleOllamaModel(HttpExchange exchange) throws IOException {
        String requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String model = extractJsonString(requestBody, "model");
        ollamaModelRequests.add(model == null ? "" : model);

        ModelSwitchReply reply;
        if (ollamaModelPolicy != null) {
            reply = ollamaModelPolicy.decide(model);
        } else if (ollamaModelStatus != 200) {
            reply = new ModelSwitchReply(ollamaModelStatus, ollamaModelErrorBody);
        } else {
            String previous = ollamaCurrentModel;
            ollamaCurrentModel = model;
            reply = new ModelSwitchReply(200, """
                    {"model":"%s","previousModel":"%s","appliedAt":"2026-12-14T00:00:00Z","persisted":false}
                    """.formatted(model, previous).trim());
        }
        respond(exchange, reply.status(), reply.body());
    }

    private String buildOllamaStatusJson() {
        boolean reachable = ollamaReachableOverride != null
                ? ollamaReachableOverride
                : "REACHABLE".equals(ollamaState);
        String version = reachable ? "\"0.40.21\"" : "null";
        String modelsJson;
        String modelCount;
        String installedFlag;
        // 与真实 Python 一致：不可达时根本不会去查 /api/tags，因此 models 为 null
        if (!reachable || ollamaTagsFailed) {
            modelsJson = "null";
            modelCount = "null";
            installedFlag = "null";
        } else {
            StringBuilder builder = new StringBuilder("[");
            for (int index = 0; index < ollamaInstalledModels.size(); index++) {
                if (index > 0) {
                    builder.append(',');
                }
                builder.append("{\"name\":\"")
                        .append(ollamaInstalledModels.get(index))
                        .append("\",\"size\":1,\"modifiedAt\":\"2026-08-11T18:08:24Z\"}");
            }
            builder.append(']');
            modelsJson = builder.toString();
            modelCount = String.valueOf(ollamaInstalledModels.size());
            installedFlag = String.valueOf(ollamaInstalledModels.contains(ollamaCurrentModel));
        }
        String reason = ollamaStatusReason == null ? "null" : "\"" + ollamaStatusReason + "\"";
        String errorKind = ollamaStatusErrorKind == null ? "null" : "\"" + ollamaStatusErrorKind + "\"";
        return """
                {"config":{"baseUrl":"http://127.0.0.1:11434","model":"%s","useProxy":true,
                "proxyMode":"system","proxySource":null,"valid":true,"errors":[],"warnings":[]},
                "state":"%s","reachable":%s,"version":%s,"proxyMode":"system","selectedModel":"%s",
                "selectedModelInstalled":%s,"models":%s,"modelCount":%s,"reason":%s,"errorKind":%s,
                "checkedAt":"2026-12-14T00:00:00Z"}
                """.formatted(ollamaCurrentModel, ollamaState, reachable, version, ollamaCurrentModel,
                installedFlag, modelsJson, modelCount, reason, errorKind).replace("\n", "").trim();
    }

    private String buildOllamaPrecheckJson() {
        boolean reachable = "REACHABLE".equals(ollamaState);
        boolean tagsOk = reachable && !ollamaTagsFailed;
        boolean installed = tagsOk && ollamaInstalledModels.contains(ollamaCurrentModel);
        boolean showOk = installed && !ollamaShowFailed;
        boolean qaReady = showOk;
        String showSupported = ollamaShowUnsupported ? "false" : "true";
        String reason = qaReady ? "null" : "\"预检查未通过\"";
        return """
                {"qaReady":%s,"checks":[
                {"name":"reachable","ok":%s,"detail":"reachable"},
                {"name":"tags","ok":%s,"detail":"tags"},
                {"name":"modelInstalled","ok":%s,"detail":"modelInstalled"},
                {"name":"show","ok":%s,"detail":"show","supported":%s}],
                "reason":%s,"model":"%s","showSupported":%s,
                "note":"预检查通过只代表可连接且模型信息可读",
                "checkedAt":"2026-12-14T00:00:00Z"}
                """.formatted(qaReady, reachable, tagsOk, installed, showOk, showSupported,
                reason, ollamaCurrentModel, showSupported).replace("\n", "").trim();
    }

    /** 从简单 JSON 中取出字符串字段（仅用于测试桩，不追求通用解析）。 */
    private static String extractJsonString(String json, String field) {
        if (json == null) {
            return null;
        }
        int keyIndex = json.indexOf('"' + field + '"');
        if (keyIndex < 0) {
            return null;
        }
        int colon = json.indexOf(':', keyIndex);
        if (colon < 0) {
            return null;
        }
        int start = json.indexOf('"', colon + 1);
        if (start < 0) {
            return null;
        }
        int end = json.indexOf('"', start + 1);
        if (end < 0) {
            return null;
        }
        return json.substring(start + 1, end);
    }

    private void parseMultipart(String body) {
        int filePart = body.indexOf("name=\"file\"");
        if (filePart >= 0) {
            int filenameStart = body.indexOf("filename=\"", filePart);
            if (filenameStart >= 0) {
                int filenameEnd = body.indexOf('"', filenameStart + 10);
                lastFileName = body.substring(filenameStart + 10, filenameEnd);
            }
            int headerEnd = body.indexOf("\r\n\r\n", filePart);
            if (headerEnd >= 0 && lastFileName != null) {
                int contentStart = headerEnd + 4;
                int boundary = body.indexOf("\r\n--", contentStart);
                String content = body.substring(contentStart, boundary >= 0 ? boundary : body.length());
                lastFileBytes = content.getBytes(StandardCharsets.ISO_8859_1);
            }
        }
        int documentIdPart = body.indexOf("name=\"document_id\"");
        if (documentIdPart >= 0) {
            int valueStart = body.indexOf("\r\n\r\n", documentIdPart) + 4;
            int valueEnd = body.indexOf("\r\n--", valueStart);
            lastDocumentId = body.substring(valueStart, valueEnd >= 0 ? valueEnd : body.length()).trim();
        }
    }
}
