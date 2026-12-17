package io.github.atengk.solid.ext.ai.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.ai.streaming.SseTokenStreamBridge;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.solid.ext.ai.request.AiChatStreamRequest;
import io.github.atengk.solid.ext.ai.service.AiChatStreamService;
import io.github.atengk.solid.ext.ai.support.AiOperatorContext;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 智能工作台命名 SSE 流式对话与跨节点取消控制器（路由前缀：{@code /admin/ext/ai/chat}，零匿名访问）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/ai/chat")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.ai", name = "enabled", havingValue = "true")
public class AiChatController {

    private final AiChatStreamService chatStreamService;
    private final AiWebOperatorResolver operatorResolver;

    /**
     * 发起命名 SSE 流式企业对话（首帧 {@code event: meta} 与响应头协同回传 {@code X-Ai-Stream-Id}/{@code X-Ai-Session-Id}，
     * 并固定下发防缓冲响应头）。
     *
     * @param request 流式对话请求体
     * @return 带抗缓冲头与流元数据的 {@code SseEmitter}
     */
    @SaCheckPermission("ext:ai:chat:use")
    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> stream(@Valid @RequestBody AiChatStreamRequest request) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        AiChatStreamService.PreparedStreamResult result = chatStreamService.streamChat(request, operator);

        HttpHeaders headers = new HttpHeaders();
        SseTokenStreamBridge.applyAntiBufferingHeaders(headers, result.streamingProperties());
        headers.set("X-Ai-Stream-Id", result.streamId());
        headers.set("X-Ai-Session-Id", String.valueOf(result.sessionId()));
        return ResponseEntity.ok()
                .headers(headers)
                .body(result.emitter());
    }

    /**
     * 主动中止本人当前在途流式生成任务（强检归属并通过 Redis Pub/Sub 广播跨节点同步取消与结算）。
     *
     * @param streamId 流式会话唯一标识
     * @return 空成功响应
     */
    @SaCheckPermission("ext:ai:chat:use")
    @PostMapping("/cancel/{streamId}")
    public Result<Void> cancel(@PathVariable String streamId) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        chatStreamService.cancelStream(streamId, operator);
        return Result.success();
    }
}
