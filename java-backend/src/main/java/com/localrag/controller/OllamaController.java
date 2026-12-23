package com.localrag.controller;

import com.localrag.service.OllamaModelSwitchService;
import com.localrag.service.OllamaStatusService;
import com.localrag.service.OllamaStatusSnapshot;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Ollama 配置与状态接口（PHASE 6-D-2）。
 *
 * <p>路由：</p>
 * <ul>
 *   <li>{@code GET /api/ollama/status}：聚合 Ollama 状态 + Q&amp;A READY（只读，恒 200）；</li>
 *   <li>{@code PUT /api/ollama/model}：切换模型（运行时 + 持久化，带一致性回滚与核验）。</li>
 * </ul>
 *
 * <p><b>职责边界（有意保持很薄）</b>：不做参数校验、不做 HTTP 调用、不做状态推断，
 * 全部委托给 {@link OllamaStatusService} 与 {@link OllamaModelSwitchService}；
 * 错误由 {@link OllamaExceptionHandler} 统一出口。</p>
 *
 * <p><b>与就绪门闸的关系</b>：这两个接口<b>不受</b>业务就绪门闸拦截
 * （{@code BusinessReadinessConfig} 放行 {@code /api/ollama/**}）。理由：状态查询需要在
 * "启动恢复未完成 / 恢复失败"时依然可观察；模型切换只影响 Ollama 配置与运行时模型，
 * 不读写业务数据，与索引恢复无关。</p>
 */
@RestController
@RequestMapping("/api/ollama")
public class OllamaController {

    private final OllamaStatusService statusService;
    private final OllamaModelSwitchService switchService;

    public OllamaController(OllamaStatusService statusService,
                            OllamaModelSwitchService switchService) {
        this.statusService = statusService;
        this.switchService = switchService;
    }

    /**
     * 查询 Ollama 状态与 Q&amp;A READY。
     *
     * @return 状态快照（HTTP 200；Python 或 Ollama 不可用时通过字段说明，不使用 5xx）
     */
    @GetMapping("/status")
    public OllamaStatusSnapshot status() {
        return statusService.snapshot();
    }

    /**
     * 切换模型：先切运行时，再原子持久化，最后双重核验；失败按需回滚。
     *
     * @param request 请求体（允许为空；为空时按"模型名不能为空"返回 400）
     * @return 切换结果与一致性证据（HTTP 200）
     */
    @PutMapping("/model")
    public OllamaModelSwitchService.ModelSwitchResult switchModel(
            @RequestBody(required = false) OllamaModelSwitchService.ModelSwitchRequest request) {
        return switchService.switchTo(request == null ? null : request.model());
    }
}
