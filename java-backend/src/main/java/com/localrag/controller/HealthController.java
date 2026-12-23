package com.localrag.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 主后端健康检查接口。
 *
 * <p>当前只检查 Java 主后端自身是否正常，不调用 Python 内部服务、SQLite 或 Ollama。</p>
 */
@RestController
@RequestMapping("/api")
public class HealthController {

    private static final String SERVICE_NAME = "localrag-backend";
    private static final String SERVICE_VERSION = "0.1.0";

    @GetMapping("/health")
    public Map<String, Object> health() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("service", SERVICE_NAME);
        body.put("status", "ok");
        body.put("version", SERVICE_VERSION);
        return body;
    }
}
