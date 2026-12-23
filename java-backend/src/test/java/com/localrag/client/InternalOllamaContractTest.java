package com.localrag.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Java DTO 与 Python 真实响应契约的一致性测试（PHASE 6-D-2）。
 *
 * <p><b>样本来源</b>：以下三段 JSON 均为 PHASE 6-D-1 对真实 Ollama <b>0.40.21</b>
 * 做只读查询（{@code /api/version}、{@code /api/tags}、{@code /api/show}）后，
 * 由真实 Python 服务产生的原始响应，未做任何手工改写（仅去除缩进以便内联）。</p>
 *
 * <p>作用：不启动任何服务即可验证"Java 的字段映射能读懂真实响应"，
 * 避免只依赖手工构造的 mock 而漏掉字段名/大小写/可空性问题。</p>
 */
class InternalOllamaContractTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    /** 真实 REACHABLE 状态（Ollama 0.40.21，3 个已安装模型）。 */
    private static final String REAL_STATUS_JSON = """
            {"config":{"baseUrl":"http://127.0.0.1:11434","model":"qwen2.5:7b","useProxy":true,
             "proxyMode":"system","proxySource":null,"valid":true,"errors":[],"warnings":[]},
             "state":"REACHABLE","reachable":true,"version":"0.40.21","proxyMode":"system",
             "selectedModel":"qwen2.5:7b","selectedModelInstalled":true,
             "models":[{"name":"nomic-embed-text:latest","size":274302450,
                        "modifiedAt":"2026-08-21T13:10:53.5763755+08:00"},
                       {"name":"qwen2.5:7b","size":4683087332,
                        "modifiedAt":"2026-08-11T18:08:24.8551816+08:00"},
                       {"name":"deepseek-r1:7b","size":4683075440,
                        "modifiedAt":"2026-05-12T13:44:57.6571591+08:00"}],
             "modelCount":3,"reason":null,"errorKind":null,
             "checkedAt":"2026-12-13T15:17:56.549000+00:00"}
            """;

    /** 真实不可达状态（Ollama 进程未运行时的实测响应）。 */
    private static final String REAL_STATUS_UNREACHABLE_JSON = """
            {"config":{"baseUrl":"http://127.0.0.1:11434","model":"qwen2.5:7b","useProxy":true,
             "proxyMode":"system","proxySource":null,"valid":true,"errors":[],"warnings":[]},
             "state":"UNREACHABLE","reachable":false,"version":null,"proxyMode":"system",
             "selectedModel":"qwen2.5:7b","selectedModelInstalled":null,"models":null,
             "modelCount":null,"reason":"Ollama 请求超时（/api/version）：timed out","errorKind":"timeout",
             "checkedAt":"2026-12-14T05:22:23.019511+00:00"}
            """;

    /** 真实预检查通过响应（四项全为 true）。 */
    private static final String REAL_PRECHECK_JSON = """
            {"qaReady":true,"checks":[
              {"name":"reachable","ok":true,"detail":"Ollama 可达，版本 0.40.21","version":"0.40.21"},
              {"name":"tags","ok":true,"detail":"/api/tags 成功，共 3 个模型","modelCount":3},
              {"name":"modelInstalled","ok":true,"detail":"模型 qwen2.5:7b 已安装"},
              {"name":"show","ok":true,"detail":"/api/show 成功（family=qwen2）","supported":true}],
             "reason":null,"model":"qwen2.5:7b","showSupported":true,
             "config":{"baseUrl":"http://127.0.0.1:11434","model":"qwen2.5:7b","useProxy":true,
              "proxyMode":"system","proxySource":null,"valid":true,"errors":[],"warnings":[]},
             "checkedAt":"2026-12-13T15:17:56.728814+00:00",
             "note":"预检查通过只代表可连接且模型信息可读，是否真的能推理由首次真实提问决定"}
            """;

    @Test
    void parsesRealReachableStatus() throws Exception {
        InternalOllamaStatus status = objectMapper.readValue(REAL_STATUS_JSON, InternalOllamaStatus.class);
        assertEquals("REACHABLE", status.state());
        assertTrue(status.reachable());
        assertEquals("0.40.21", status.version());
        assertEquals("qwen2.5:7b", status.selectedModel());
        assertTrue(status.selectedModelInstalled());
        assertEquals(3, status.modelCount());
        assertNotNull(status.models());
        assertEquals(3, status.models().size());
        assertEquals("qwen2.5:7b", status.models().get(1).name());
        assertEquals(4683087332L, status.models().get(1).size());
        assertNull(status.reason());
        assertNull(status.errorKind());
        assertNotNull(status.config());
        assertEquals("http://127.0.0.1:11434", status.config().baseUrl());
        assertTrue(status.config().valid());
        assertTrue(status.config().errors().isEmpty());
    }

    @Test
    void parsesRealUnreachableStatusWithNullModels() throws Exception {
        InternalOllamaStatus status =
                objectMapper.readValue(REAL_STATUS_UNREACHABLE_JSON, InternalOllamaStatus.class);
        assertEquals("UNREACHABLE", status.state());
        assertFalse(status.reachable());
        assertNull(status.version());
        assertNull(status.models(), "不可达时 models 必须是 null（而不是空列表）");
        assertNull(status.modelCount());
        assertNull(status.selectedModelInstalled());
        assertEquals("timeout", status.errorKind());
        assertNotNull(status.reason());
    }

    @Test
    void parsesRealPrecheckResponse() throws Exception {
        InternalOllamaPrecheck precheck =
                objectMapper.readValue(REAL_PRECHECK_JSON, InternalOllamaPrecheck.class);
        assertTrue(precheck.qaReady());
        assertTrue(precheck.showSupported());
        assertEquals("qwen2.5:7b", precheck.model());
        assertNull(precheck.reason());
        assertEquals(4, precheck.checks().size());
        assertEquals("reachable", precheck.checks().get(0).name());
        assertTrue(precheck.checks().get(3).ok());
        assertTrue(precheck.checks().get(3).detail().contains("family=qwen2"));
        assertNotNull(precheck.note());
    }

    @Test
    void parsesModelSwitchResult() throws Exception {
        String json = """
                {"model":"deepseek-r1:7b","previousModel":"qwen2.5:7b",
                 "appliedAt":"2026-12-14T05:00:00+00:00","persisted":false}
                """;
        InternalOllamaModelSwitchResult result =
                objectMapper.readValue(json, InternalOllamaModelSwitchResult.class);
        assertEquals("deepseek-r1:7b", result.model());
        assertEquals("qwen2.5:7b", result.previousModel());
        assertFalse(result.persisted());
    }
}
