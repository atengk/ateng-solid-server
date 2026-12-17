package io.github.atengk.solid.ext.ai.audit;

import io.github.atengk.solid.ext.ai.enums.AiAuditInvokeSource;
import io.github.atengk.solid.ext.ai.enums.AiAuditStatus;
import lombok.Builder;

import java.math.BigDecimal;

/**
 * 写入永久脱敏审计流水表 {@code ext_ai_audit_log} 的内部指令。
 *
 * @param tenantId              所属工作租户主键
 * @param traceId               链路追踪标识
 * @param sessionId             会话主键（可空）
 * @param assistantId           助手主键（可空）
 * @param userId                调用人用户主键
 * @param username              调用账号名快照
 * @param invokeSource          调用来源
 * @param modelId               模型主键（可空）
 * @param modelCode             模型编码（可空）
 * @param modelType             模型类型（可空）
 * @param inputPricePerMillion  输入百万 Token 单价（可空）
 * @param outputPricePerMillion 输出百万 Token 单价（可空）
 * @param rawPrompt             原始输入文本（落库前自动强制 PII 脱敏并截断）
 * @param rawResponse           原始回复文本（落库前自动强制 PII 脱敏并截断）
 * @param promptTokens          输入 Token 数
 * @param completionTokens      输出 Token 数
 * @param totalTokens           总 Token 数
 * @param estimated             是否为取消/断线场景估算用量
 * @param firstTokenMs          流式首字延迟毫秒数（可空）
 * @param durationMs            总耗时毫秒数
 * @param status                执行结果状态
 * @param errorCode             业务或异常错误码（可空）
 * @param errorMessage          错误摘要（可空）
 * @author Ateng
 * @since 2026-12-17
 */
@Builder
public record AiAuditWriteCommand(
        Long tenantId,
        String traceId,
        Long sessionId,
        Long assistantId,
        Long userId,
        String username,
        AiAuditInvokeSource invokeSource,
        Long modelId,
        String modelCode,
        String modelType,
        BigDecimal inputPricePerMillion,
        BigDecimal outputPricePerMillion,
        String rawPrompt,
        String rawResponse,
        int promptTokens,
        int completionTokens,
        int totalTokens,
        boolean estimated,
        Long firstTokenMs,
        long durationMs,
        AiAuditStatus status,
        String errorCode,
        String errorMessage
) {
}
