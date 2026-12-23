package com.localrag.controller;

import com.localrag.service.ChatService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 问答对外接口（PHASE 4.1-A / S5）。
 *
 * <p>路由：</p>
 * <ul>
 *   <li>{@code POST /api/chat}：一次问答（校验 + Python 调用 + 成对持久化）；</li>
 *   <li>{@code GET /api/chat/conversations/{conversationId}/messages}：会话历史消息。</li>
 * </ul>
 *
 * <p>职责边界（有意保持"薄"）：</p>
 * <ul>
 *   <li><b>不</b>做任何参数校验或 conversationId 规范化——全部复用 S3
 *       {@link com.localrag.service.ChatRequestValidator}（由 {@link ChatService} 调用），
 *       避免出现第二套校验规则；</li>
 *   <li><b>不</b>直接访问数据库、<b>不</b>调用 Python Client、<b>不</b>重新拼装或补全来源字段，
 *       来源与检索统计一律原样透传 S4 {@link ChatService.AnswerResult}；</li>
 *   <li>校验失败 → {@code ChatValidationException} → 400 {@code VALIDATION_ERROR}
 *       （既有 {@link DocumentExceptionHandler}）；上游故障 → 502/504（既有
 *       {@link InternalAiExceptionHandler}）；持久化失败<b>不</b>在此处理：S4 已降级为
 *       200 + {@code persisted=false}。</li>
 * </ul>
 *
 * <p>请求体允许为空（{@code required = false}）：空 body 交给业务层按"问题不能为空"
 * 统一拒绝，返回 400 {@code VALIDATION_ERROR}，而不是抛出框架默认的不可读请求异常。</p>
 */
@RestController
@RequestMapping("/api/chat")
public class ChatController {

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    /**
     * 执行一次问答。
     *
     * @param request 问答请求（{@code conversationId} 可空，为空时由业务层生成 32 位 UUID）
     * @return 回答、来源、检索统计与持久化状态（HTTP 200）
     */
    @PostMapping
    public ChatService.AnswerResult ask(
            @RequestBody(required = false) ChatService.ChatRequest request) {
        return chatService.ask(request);
    }

    /**
     * 查询某个会话的历史消息（按 id 升序，不分页；未知会话返回空数组）。
     *
     * @param conversationId 会话标识（必填，会先规范化）
     * @return 历史消息列表
     */
    @GetMapping("/conversations/{conversationId}/messages")
    public List<ChatService.MessageView> history(@PathVariable String conversationId) {
        return chatService.history(conversationId);
    }
}
