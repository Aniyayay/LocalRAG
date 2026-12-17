package com.localrag;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * LocalRAG 主后端启动类。
 *
 * <p>本阶段提供应用骨架、健康检查、SQLite 持久化与 Python 内部 AI 服务的 HTTP 通信；
 * 文档管理、问答业务与前端留待后续阶段实现。</p>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class LocalRagApplication {

    public static void main(String[] args) {
        SpringApplication.run(LocalRagApplication.class, args);
    }
}
