package com.localrag.client;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.localrag.client.exception.InternalAiException;
import com.localrag.client.exception.InternalAiHttpException;
import com.localrag.client.exception.InternalAiInvalidResponseException;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Python 内部 AI 服务的 HTTP 客户端。
 *
 * <p>职责：拼接地址、执行同步 HTTP、把响应映射为 DTO 并校验必要字段；
 * 不在 Controller 中编写任何 HTTP 调用逻辑。响应体先按字符串读取、再用
 * Jackson 显式解析，以便把"JSON 非法/字段缺失"与"网络通信失败"区分为不同异常。</p>
 */
@Component
public class InternalAiClient {

    static final String HEALTH_PATH = "/internal/health";
    static final String INDEX_STATUS_PATH = "/internal/index/status";
    static final String PROCESS_PATH = "/internal/documents/process";
    static final String INDEX_DOCUMENTS_PATH = "/internal/index/documents";
    static final String REBUILD_PATH = "/internal/index/rebuild";
    static final String RAG_ANSWER_PATH = "/internal/rag/answer";
    static final String OLLAMA_STATUS_PATH = "/internal/ollama/status";
    static final String OLLAMA_PRECHECK_PATH = "/internal/ollama/precheck";
    static final String OLLAMA_MODEL_PATH = "/internal/ollama/model";

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    public InternalAiClient(RestClient internalAiRestClient, ObjectMapper objectMapper) {
        this.restClient = internalAiRestClient;
        this.objectMapper = objectMapper;
    }

    /**
     * 调用内部 AI 服务健康检查。
     */
    public InternalHealthResponse health() {
        InternalHealthResponse response = getJson(
                () -> restClient.get().uri(HEALTH_PATH).retrieve().body(String.class),
                InternalHealthResponse.class);
        validateHealth(response);
        return response;
    }

    /**
     * 上传文档到 Python 内部服务，完成解析、切片与 Embedding。
     *
     * @param file       待处理文件（文件名会保持原始名称，Python 据此生成来源信息）
     * @param documentId 服务端生成的文档 ID
     */
    public ProcessedDocumentResponse processDocument(Path file, String documentId) {
        return getJson(() -> {
            MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
            body.add("document_id", documentId);
            body.add("file", new FileSystemResource(file));
            return restClient.post()
                    .uri(PROCESS_PATH)
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(body)
                    .retrieve()
                    .body(String.class);
        }, ProcessedDocumentResponse.class);
    }

    /**
     * 以 document_id 为单位同步单文档索引（幂等 upsert）。
     */
    public IndexDocumentResponse indexDocument(String documentId, List<ProcessedChunk> chunks) {
        return getJson(() -> {
            Map<String, Object> payload = Map.of("document_id", documentId, "chunks", chunks);
            return restClient.post()
                    .uri(INDEX_DOCUMENTS_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(String.class);
        }, IndexDocumentResponse.class);
    }

    /**
     * 删除单文档索引（幂等；Python 对不存在的文档返回 deleted=false）。
     */
    public DeleteIndexResponse deleteIndexDocument(String documentId) {
        return getJson(
                () -> restClient.delete()
                        .uri(INDEX_DOCUMENTS_PATH + "/{documentId}", documentId)
                        .retrieve()
                        .body(String.class),
                DeleteIndexResponse.class);
    }

    /**
     * 查询 Python 内部服务的索引状态（只读，不改变任何索引数据）。
     *
     * <p>对应 {@code GET /internal/index/status}，返回文档数、Chunk 数、
     * FAISS/BM25 就绪标志、索引是否已构建与 Embedding 是否加载。</p>
     *
     * @throws com.localrag.client.exception.InternalAiHttpException            非 2xx 响应
     * @throws com.localrag.client.exception.InternalAiInvalidResponseException 响应为空/非 JSON/字段缺失
     * @throws com.localrag.client.exception.InternalAiException                 其他通信失败（连接、超时等）
     */
    public IndexStatus indexStatus() {
        IndexStatus status = getJson(
                () -> restClient.get().uri(INDEX_STATUS_PATH).retrieve().body(String.class),
                IndexStatus.class);
        validateIndexStatus(status);
        return status;
    }

    /**
     * 全量索引重建（Python 先校验全部数据、构建候选索引，成功后整体替换）。
     *
     * <p>请求体为 Java 从 SQLite 导出的文档与 Chunk 数据；Python 侧不重新计算
     * Embedding，直接使用请求中的向量字节。成功时返回重建后的计数与索引状态；
     * 数据不合法由 Python 返回 422，重建失败返回 500；网络异常、超时与响应
     * 结构异常各自映射为既有的明确异常类型，不做静默降级。</p>
     *
     * @param request 全量重建请求（调用方负责只包含 READY 文档）
     * @throws com.localrag.client.exception.InternalAiHttpException            非 2xx 响应
     * @throws com.localrag.client.exception.InternalAiInvalidResponseException 响应体为空/非 JSON/字段缺失
     * @throws com.localrag.client.exception.InternalAiException                 其他通信失败（连接、超时等）
     */
    public RebuildIndexResponse rebuildIndex(RebuildIndexRequest request) {
        RebuildIndexResponse response = getJson(
                () -> restClient.post()
                        .uri(REBUILD_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(request)
                        .retrieve()
                        .body(String.class),
                RebuildIndexResponse.class);
        validateRebuildResponse(response);
        return response;
    }

    /**
     * 调用 Python 内部问答接口（检索 + 上下文构建 + Ollama 生成一体）。
     *
     * <p>对应 {@code POST /internal/rag/answer}。本方法只负责传输与响应结构校验：
     * <ul>
     *   <li>不做业务参数校验（{@code question} 非空、{@code topK}/{@code candidateK} 取值
     *       由调用方 {@code ChatService} 负责）；</li>
     *   <li>不传 {@code conversationId}（会话标识只属于 Java 对外接口）；</li>
     *   <li>不把"模型调用失败"解释为拒答——拒答只由 Python 在"检索无据"时通过
     *       {@code refused=true} 表达；Python 的 Ollama 故障按契约返回 HTTP 502，
     *       在 Java 侧即表现为 {@link com.localrag.client.exception.InternalAiHttpException}。</li>
     * </ul>
     *
     * @param request 问答请求（问题 + 检索参数）
     * @return Python 返回的回答、拒答标志、模型名、来源列表与检索聚合统计
     * @throws com.localrag.client.exception.InternalAiHttpException            非 2xx 响应（保留上游状态码）
     * @throws com.localrag.client.exception.InternalAiInvalidResponseException 响应为空/非 JSON/缺必需字段
     * @throws com.localrag.client.exception.InternalAiException                 其他通信失败（连接拒绝、连接超时、读取超时等）
     */
    public RagAnswerResponse answerQuestion(RagAnswerRequest request) {
        RagAnswerResponse response = getJson(
                () -> restClient.post()
                        .uri(RAG_ANSWER_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(request)
                        .retrieve()
                        .body(String.class),
                RagAnswerResponse.class);
        validateRagAnswerResponse(response);
        return response;
    }

    private <T> T getJson(Supplier<String> call, Class<T> type) {
        String body = translate(call);
        if (body == null || body.isBlank()) {
            throw new InternalAiInvalidResponseException("内部 AI 服务返回空响应体");
        }
        try {
            return objectMapper.readValue(body, type);
        } catch (JsonProcessingException ex) {
            throw new InternalAiInvalidResponseException("内部 AI 服务响应不是合法 JSON", ex);
        }
    }

    private <T> T translate(Supplier<T> call) {
        try {
            return call.get();
        } catch (RestClientResponseException ex) {
            throw new InternalAiHttpException(
                    ex.getStatusCode().value(),
                    "内部 AI 服务返回 HTTP " + ex.getStatusCode().value(),
                    ex);
        } catch (InternalAiException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw InternalAiExceptionMapper.map(ex);
        }
    }

    private static void validateHealth(InternalHealthResponse response) {
        List<String> missing = new ArrayList<>();
        if (response.status() == null || response.status().isBlank()) {
            missing.add("status");
        }
        if (response.service() == null
                || response.service().name() == null
                || response.service().version() == null) {
            missing.add("service");
        }
        if (response.embedding() == null
                || response.embedding().model() == null
                || response.embedding().loaded() == null) {
            missing.add("embedding");
        }
        if (response.index() == null
                || response.index().documentCount() == null
                || response.index().chunkCount() == null
                || response.index().faissReady() == null
                || response.index().bm25Ready() == null) {
            missing.add("index");
        }
        if (response.ollama() == null || response.ollama().reachable() == null) {
            missing.add("ollama");
        }
        if (!missing.isEmpty()) {
            throw new InternalAiInvalidResponseException(
                    "内部 AI 服务响应缺少必要字段: " + String.join(", ", missing));
        }
    }

    /**
     * 校验问答响应：{@code answer / refused / model / sources} 必须齐全。
     *
     * <p>来源明细中的可选字段（{@code documentId / pageNumber / chunkIndex /
     * startOffset / endOffset / score / snippet}）允许为 {@code null}——PHASE 4.2 之前
     * Python 尚未提供全部字段，此处不做"完整性"要求，也绝不补齐默认值。</p>
     */
    private static void validateRagAnswerResponse(RagAnswerResponse response) {
        if (response == null) {
            throw new InternalAiInvalidResponseException("内部 AI 服务返回空问答响应");
        }
        List<String> missing = new ArrayList<>();
        if (response.answer() == null || response.answer().isBlank()) {
            missing.add("answer");
        }
        if (response.refused() == null) {
            missing.add("refused");
        }
        if (response.model() == null || response.model().isBlank()) {
            missing.add("model");
        }
        if (response.sources() == null) {
            missing.add("sources");
        }
        if (!missing.isEmpty()) {
            throw new InternalAiInvalidResponseException(
                    "内部 AI 服务问答响应缺少必要字段: " + String.join(", ", missing));
        }
    }

    /**
     * 校验索引状态响应：六个字段必须齐全，避免把结构不完整的响应当成真实状态。
     */
    private static void validateIndexStatus(IndexStatus status) {
        if (status == null) {
            throw new InternalAiInvalidResponseException("内部 AI 服务返回空索引状态");
        }
        List<String> missing = new ArrayList<>();
        if (status.documentCount() == null) {
            missing.add("document_count");
        }
        if (status.chunkCount() == null) {
            missing.add("chunk_count");
        }
        if (status.faissReady() == null) {
            missing.add("faiss_ready");
        }
        if (status.bm25Ready() == null) {
            missing.add("bm25_ready");
        }
        if (status.indexBuilt() == null) {
            missing.add("index_built");
        }
        if (status.embeddingLoaded() == null) {
            missing.add("embedding_loaded");
        }
        if (!missing.isEmpty()) {
            throw new InternalAiInvalidResponseException(
                    "内部 AI 服务索引状态缺少必要字段: " + String.join(", ", missing));
        }
    }

    /**
     * 校验全量重建响应：计数与索引状态字段必须齐全，避免把结构不完整的响应
     * 当成重建成功（例如 Python 返回 200 但缺少 index 快照）。
     */
    private static void validateRebuildResponse(RebuildIndexResponse response) {
        if (response == null) {
            throw new InternalAiInvalidResponseException("内部 AI 服务返回空重建响应");
        }
        List<String> missing = new ArrayList<>();
        if (response.documentCount() == null) {
            missing.add("document_count");
        }
        if (response.chunkCount() == null) {
            missing.add("chunk_count");
        }
        if (response.index() == null) {
            missing.add("index");
        } else {
            if (response.index().documentCount() == null) {
                missing.add("index.document_count");
            }
            if (response.index().chunkCount() == null) {
                missing.add("index.chunk_count");
            }
            if (response.index().faissReady() == null) {
                missing.add("index.faiss_ready");
            }
            if (response.index().bm25Ready() == null) {
                missing.add("index.bm25_ready");
            }
            if (response.index().indexBuilt() == null) {
                missing.add("index.index_built");
            }
            if (response.index().embeddingLoaded() == null) {
                missing.add("index.embedding_loaded");
            }
        }
        if (!missing.isEmpty()) {
            throw new InternalAiInvalidResponseException(
                    "内部 AI 服务重建响应缺少必要字段: " + String.join(", ", missing));
        }
    }

    // ------------------------------------------------------------------
    // PHASE 6-D-2：Ollama 状态 / 预检查 / 模型切换（Python 侧 PHASE 6-D-1 已实现）
    // ------------------------------------------------------------------

    /**
     * 查询 Python 侧 Ollama 只读状态（{@code GET /internal/ollama/status}）。
     *
     * <p>该方法只做传输与结构校验，不做任何"是否可用"的推断——
     * 状态判定统一由调用方（{@code OllamaStatusService}）根据字段组合得出。</p>
     */
    public InternalOllamaStatus ollamaStatus() {
        InternalOllamaStatus response = getJson(
                () -> restClient.get().uri(OLLAMA_STATUS_PATH).retrieve().body(String.class),
                InternalOllamaStatus.class);
        validateOllamaStatus(response);
        return response;
    }

    /**
     * 查询 Python 侧 Q&amp;A 预检查结果（{@code GET /internal/ollama/precheck}）。
     *
     * <p>预检查只使用 {@code /api/version}、{@code /api/tags}、{@code /api/show}，
     * 不产生任何生成请求。</p>
     */
    public InternalOllamaPrecheck ollamaPrecheck() {
        InternalOllamaPrecheck response = getJson(
                () -> restClient.get().uri(OLLAMA_PRECHECK_PATH).retrieve().body(String.class),
                InternalOllamaPrecheck.class);
        validateOllamaPrecheck(response);
        return response;
    }

    /**
     * 请求 Python 切换运行时模型（{@code PUT /internal/ollama/model}）。
     *
     * <p>Python 侧会先用 {@code /api/tags} 与 {@code /api/show} 校验目标模型；
     * 校验或切换失败时抛 {@link InternalAiHttpException}（保留上游状态码：
     * 422 模型未安装 / 409 不支持 / 503 不可用 / 502 交互失败），
     * 且<b>保证运行时模型保持原值</b>。</p>
     *
     * @param model 目标模型名
     */
    public InternalOllamaModelSwitchResult switchOllamaModel(String model) {
        InternalOllamaModelSwitchResult response = getJson(
                () -> restClient.put()
                        .uri(OLLAMA_MODEL_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new OllamaModelSwitchRequest(model))
                        .retrieve()
                        .body(String.class),
                InternalOllamaModelSwitchResult.class);
        validateOllamaModelSwitch(response);
        return response;
    }

    private static void validateOllamaStatus(InternalOllamaStatus status) {
        if (status == null) {
            throw new InternalAiInvalidResponseException("内部 AI 服务返回空 Ollama 状态");
        }
        List<String> missing = new ArrayList<>();
        if (status.state() == null || status.state().isBlank()) {
            missing.add("state");
        }
        if (status.selectedModel() == null || status.selectedModel().isBlank()) {
            missing.add("selectedModel");
        }
        if (!missing.isEmpty()) {
            throw new InternalAiInvalidResponseException(
                    "内部 AI 服务 Ollama 状态缺少必要字段: " + String.join(", ", missing));
        }
    }

    private static void validateOllamaPrecheck(InternalOllamaPrecheck precheck) {
        if (precheck == null) {
            throw new InternalAiInvalidResponseException("内部 AI 服务返回空 Q&A 预检查结果");
        }
        List<String> missing = new ArrayList<>();
        if (precheck.qaReady() == null) {
            missing.add("qaReady");
        }
        if (precheck.checks() == null) {
            missing.add("checks");
        }
        if (!missing.isEmpty()) {
            throw new InternalAiInvalidResponseException(
                    "内部 AI 服务 Q&A 预检查缺少必要字段: " + String.join(", ", missing));
        }
    }

    private static void validateOllamaModelSwitch(InternalOllamaModelSwitchResult result) {
        if (result == null) {
            throw new InternalAiInvalidResponseException("内部 AI 服务返回空模型切换结果");
        }
        List<String> missing = new ArrayList<>();
        if (result.model() == null || result.model().isBlank()) {
            missing.add("model");
        }
        if (!missing.isEmpty()) {
            throw new InternalAiInvalidResponseException(
                    "内部 AI 服务模型切换结果缺少必要字段: " + String.join(", ", missing));
        }
    }
}
