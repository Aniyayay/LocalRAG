package com.localrag.controller;

import com.localrag.service.IndexStatusService;
import com.localrag.service.IndexStatusSnapshot;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 索引与恢复状态查询接口（只读）。
 *
 * <p>路由：{@code GET /api/index/status}。
 *
 * <p>语义说明：
 * <ul>
 *   <li>始终返回 HTTP 200 + 状态快照；HTTP 200 只代表"状态查询本身成功"，
 *       **不代表**业务已经就绪；业务是否可用看响应中的 {@code status} / {@code ready}；</li>
 *   <li>该接口在业务未就绪时仍可访问（已在业务门闸中放行），便于观察恢复失败原因；</li>
 *   <li>只查询，不触发恢复、不重试、不修改任何状态。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api")
public class IndexStatusController {

    private final IndexStatusService indexStatusService;

    public IndexStatusController(IndexStatusService indexStatusService) {
        this.indexStatusService = indexStatusService;
    }

    @GetMapping("/index/status")
    public IndexStatusSnapshot status() {
        return indexStatusService.snapshot();
    }
}
