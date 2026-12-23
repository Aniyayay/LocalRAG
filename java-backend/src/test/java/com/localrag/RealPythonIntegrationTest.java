package com.localrag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * PHASE 4.2-E：Java ↔ 真实 Python 内部服务联调测试（默认禁用）。
 *
 * <p><b>启用方式</b>：设置环境变量 {@code LOCALRAG_REAL_PYTHON=true} 后运行
 * {@code mvn test -Dtest=RealPythonIntegrationTest}。默认不启用，避免常规回归依赖外部服务。</p>
 *
 * <p><b>前提条件（测试不负责满足）</b>：</p>
 * <ol>
 *   <li>真实 Python 内部服务已在 {@code 127.0.0.1:8001} 运行（含 BGE 模型）；</li>
 *   <li>本地 Ollama 已运行且已安装 {@code qwen2.5:7b}；</li>
 *   <li><b>Ollama 需已预热</b>：冷加载 {@code qwen2.5:7b} 实测约 64 秒，会超过 Java 对内部服务的
 *       60 秒读取超时，导致首个真实问答返回 504；预热方式为直接向 Ollama 发一次极简 chat（不停止/重启 Ollama）；</li>
 *   <li>本测试<b>不启动、不停止</b> Python 与 Ollama，也不修改任何真实服务配置。</li>
 * </ol>
 *
 * <p><b>副作用与清理要求</b>：</p>
 * <ul>
 *   <li>Java 启动恢复会对运行中的 Python 执行一次全量索引重建，索引内容变为
 *       <b>本测试专用数据库</b>的数据；因此请在手工联调完成后执行，或事先确认可接受。</li>
 *   <li>专用数据库与上传目录位于 {@code .tmp/phase-4-2-e/java-it/<uuid>/}，不触碰正式库；
 *       如需清理请人工删除该目录（测试自身不删除）。</li>
 *   <li>测试内部先用"空索引"验证拒答、再上传一份 TXT 验证真实问答，全部在单个方法内按固定顺序完成，
 *       不依赖测试方法之间的执行顺序。</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(
        named = "LOCALRAG_REAL_PYTHON", matches = "true")
class RealPythonIntegrationTest {

    private static final String REAL_PYTHON_BASE_URL = "http://127.0.0.1:8001";

    private static final Path WORK_DIR = createWorkDir();
    private static final Path DB_PATH = WORK_DIR.resolve("localrag.db");
    private static final Path STORAGE_PATH = WORK_DIR.resolve("uploads");

    private static Path createWorkDir() {
        Path dir = Path.of(".tmp", "phase-4-2-e", "java-it",
                java.util.UUID.randomUUID().toString());
        try {
            Files.createDirectories(dir.resolve("uploads"));
        } catch (IOException e) {
            throw new IllegalStateException("无法创建联调测试目录", e);
        }
        return dir;
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("localrag.database.path", DB_PATH::toString);
        registry.add("localrag.documents.storage-path", STORAGE_PATH::toString);
        // 真实 Python 服务（不使用任何 Mock）
        registry.add("localrag.internal-ai.base-url", () -> REAL_PYTHON_BASE_URL);
    }

    private static final String TXT_FACT = "REAL-IT-8842";
    /** 第二份文档：使本测试专用语料至少有 2 个 Chunk，从而能观测 topK=2 的效果。 */
    private static final String TXT_FACT_2 = "REAL-IT-9207";
    private static final ObjectMapper HTTP_JSON = new ObjectMapper();

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static String bodyOf(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void realPythonChainAnswersWithRealSourcesAndPersists() throws Exception {
        // 0) 前提：真实 Python 就绪（BGE 已加载 + Ollama 可达）
        Map<?, ?> health = readHealthByJdk();
        assertNotNull(health, "真实 Python 服务不可达");
        Map<?, ?> embedding = (Map<?, ?>) health.get("embedding");
        Map<?, ?> ollama = (Map<?, ?>) health.get("ollama");
        assertEquals(Boolean.TRUE, embedding.get("loaded"), "BGE 模型未就绪");
        assertEquals(Boolean.TRUE, ollama.get("reachable"), "Ollama 不可达");

        // 1) 空索引：程序级拒答（Java 启动恢复已用本测试空库重建索引）
        MvcResult refused = mockMvc.perform(post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"真实联调：这个知识库里有什么内容？\","
                        + "\"conversationId\":\"real-it-empty\"}")).andReturn();
        assertEquals(200, refused.getResponse().getStatus(), bodyOf(refused));
        String refusedBody = bodyOf(refused);
        assertTrue(refusedBody.contains("\"refused\":true"), refusedBody);
        assertTrue(refusedBody.contains("未检索到相关资料"), refusedBody);
        assertTrue(refusedBody.contains("\"persisted\":true"), refusedBody);

        // 2) 上传真实 TXT 文档（走 Java 上传接口 → Python 解析/切片/Embedding → 索引 upsert）
        MockMultipartFile file = new MockMultipartFile(
                "file", "real-it.txt", "text/plain",
                ("真实联调测试文档\n唯一特征编号：" + TXT_FACT + "。\n用途：验证 Java 与真实 Python 的问答链路。\n")
                        .getBytes(StandardCharsets.UTF_8));
        MvcResult uploaded = mockMvc.perform(multipart("/api/documents").file(file)).andReturn();
        assertEquals(201, uploaded.getResponse().getStatus(), bodyOf(uploaded));
        String uploadBody = bodyOf(uploaded);
        assertTrue(uploadBody.contains("\"status\":\"READY\""), uploadBody);

        // 3) 真实问答：BGE + FAISS + BM25 + RRF + Ollama 全链路
        MvcResult answered = mockMvc.perform(post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"real-it.txt 里的唯一特征编号是什么？\","
                        + "\"conversationId\":\"real-it-answer\"}")).andReturn();
        assertEquals(200, answered.getResponse().getStatus(), bodyOf(answered));
        String answerBody = bodyOf(answered);
        assertTrue(answerBody.contains("\"refused\":false"), answerBody);
        assertTrue(answerBody.contains("\"persisted\":true"), answerBody);
        assertTrue(answerBody.contains("real-it.txt"), answerBody);
        assertTrue(answerBody.contains("\"sourceType\":\"txt\""), answerBody);
        assertTrue(answerBody.contains("\"pageNumber\":1"), answerBody);
        assertTrue(answerBody.contains(TXT_FACT) || answerBody.contains("唯一特征编号"),
                "回答或来源片段应包含被测事实: " + answerBody);
        assertTrue(answerBody.contains("\"top_k\":5"), answerBody);
        assertTrue(answerBody.contains("\"candidate_k\":20"), answerBody);

        // 4) 持久化：两轮问答各成对写入
        MvcResult history = mockMvc.perform(
                get("/api/chat/conversations/{id}/messages", "real-it-answer")).andReturn();
        assertEquals(200, history.getResponse().getStatus());
        String historyBody = bodyOf(history);
        assertTrue(historyBody.contains("\"role\":\"user\""), historyBody);
        assertTrue(historyBody.contains("\"role\":\"assistant\""), historyBody);
        assertTrue(historyBody.contains("real-it.txt"), "历史回读应包含来源: " + historyBody);

        Integer messages = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM chat_messages", Integer.class);
        assertEquals(4, messages, "两轮问答应写入 4 条消息（每轮 user+assistant）");

        // 5) 参数校验不进入 Python 链路（快速回归）
        MvcResult invalid = mockMvc.perform(post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"任意问题\",\"topK\":21}")).andReturn();
        assertEquals(400, invalid.getResponse().getStatus());
        assertTrue(bodyOf(invalid).contains("VALIDATION_ERROR"));

        // 6) 第二份文档：让本测试专用语料达到 2 个 Chunk，以便观测 topK=2 的真实效果
        MockMultipartFile secondFile = new MockMultipartFile(
                "file", "real-it-second.txt", "text/plain",
                ("真实联调第二份文档\n唯一编号：" + TXT_FACT_2 + "。\n用于验证候选数量与 topK 截断。\n")
                        .getBytes(StandardCharsets.UTF_8));
        MvcResult secondUpload = mockMvc.perform(
                multipart("/api/documents").file(secondFile)).andReturn();
        assertEquals(201, secondUpload.getResponse().getStatus(), bodyOf(secondUpload));
        assertTrue(bodyOf(secondUpload).contains("\"status\":\"READY\""), bodyOf(secondUpload));

        // 7) 合法参数组合的真实贯通：topK=1/candidateK=1 与 topK=2/candidateK=5
        JsonNode single = HTTP_JSON.readTree(postChat(
                "{\"question\":\"这个知识库里的唯一编号是什么？\",\"conversationId\":\"real-it-topk1\","
                        + "\"topK\":1,\"candidateK\":1}"));
        assertEquals(1, single.path("retrieval").path("top_k").asInt(), single.toString());
        assertEquals(1, single.path("retrieval").path("candidate_k").asInt(), single.toString());
        assertEquals(1, single.path("retrieval").path("hits").asInt(), single.toString());
        assertEquals(1, single.path("sources").size(), "topK=1 时真实链路应只返回 1 条来源");

        JsonNode pair = HTTP_JSON.readTree(postChat(
                "{\"question\":\"这个知识库里的唯一编号是什么？\",\"conversationId\":\"real-it-topk2\","
                        + "\"topK\":2,\"candidateK\":5}"));
        assertEquals(2, pair.path("retrieval").path("top_k").asInt(), pair.toString());
        assertEquals(5, pair.path("retrieval").path("candidate_k").asInt(), pair.toString());
        assertEquals(2, pair.path("sources").size(),
                "topK=2 且语料 2 Chunk 时应返回 2 条来源: " + pair);

        // 8) 两轮参数问答同样成对落库（4 条 -> 8 条）
        assertEquals(8, (int) jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM chat_messages", Integer.class));

        List<Map<String, Object>> documents = jdbcTemplate.queryForList("SELECT * FROM documents");
        assertEquals(2, documents.size(), "专用库应有两份文档: " + documents);
    }

    private String postChat(String json) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json)).andReturn();
        assertEquals(200, result.getResponse().getStatus(), bodyOf(result));
        return bodyOf(result);
    }

    /** 直接读真实 Python 健康检查（MockMvc 只服务本应用，不能借它访问外部端口）。 */
    private static Map<?, ?> readHealthByJdk() throws Exception {
        java.net.http.HttpClient client = java.net.http.HttpClient.newHttpClient();
        java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder()
                .uri(java.net.URI.create(REAL_PYTHON_BASE_URL + "/internal/health"))
                .timeout(java.time.Duration.ofSeconds(10))
                .GET().build();
        java.net.http.HttpResponse<String> response =
                client.send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            return null;
        }
        return new com.fasterxml.jackson.databind.ObjectMapper()
                .readValue(response.body(), Map.class);
    }
}
