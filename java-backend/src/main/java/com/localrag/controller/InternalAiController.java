package com.localrag.controller;

import com.localrag.client.InternalAiClient;
import com.localrag.client.InternalHealthResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 内部 AI 服务状态查看接口。
 *
 * <p>与 {@code /api/health}（Java 自身健康）保持语义分离：
 * 本接口如实返回 Python 内部 AI 服务的真实状态；Python 不可用时由全局
 * 异常处理器返回明确的错误码，不影响 Java 自身健康判断。</p>
 */
@RestController
@RequestMapping("/api")
public class InternalAiController {

    private final InternalAiClient internalAiClient;

    public InternalAiController(InternalAiClient internalAiClient) {
        this.internalAiClient = internalAiClient;
    }

    @GetMapping("/internal/health")
    public Map<String, Object> internalHealth() {
        InternalHealthResponse health = internalAiClient.health();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("available", true);
        body.put("health", health);
        return body;
    }
}
