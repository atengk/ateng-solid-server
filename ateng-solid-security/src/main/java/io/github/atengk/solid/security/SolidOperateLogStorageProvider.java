package io.github.atengk.solid.security;

import io.github.atengk.boot.core.audit.OperateLogModel;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.web.audit.OperateLogStorageProvider;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.util.ClientAgentFormatUtil;
import io.github.atengk.solid.common.util.ClientAgentFormatUtil.ClientAgentSnapshot;
import io.github.atengk.solid.system.api.command.OperateAuditCommand;
import io.github.atengk.solid.system.api.service.RemoteAuditLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.StringUtils;

import java.util.UUID;

/**
 * 操作审计日志跨壳委派存储提供器：将 {@link OperateLogModel} 安全转换为带唯一幂等 {@code eventId} 的
 * {@link OperateAuditCommand} 并委派 {@link RemoteAuditLogService#recordOperateLog}，确保单体与微服务共享统一落库链路且绝不阻断业务请求。
 *
 * @author Ateng
 * @since 2026-11-29
 */
@Slf4j
@RequiredArgsConstructor
public class SolidOperateLogStorageProvider implements OperateLogStorageProvider {

    private final RemoteAuditLogService remoteAuditLogService;

    @Override
    public void store(OperateLogModel logModel) {
        if (logModel == null) {
            return;
        }
        Long effectiveTenantId = parseLongOrDefault(logModel.getTenantId(), SolidConstants.PLATFORM_TENANT_ID, "tenantId");
        Long userId = parseLongOrDefault(logModel.getUserId(), null, "userId");
        try {
            String extraJson = logModel.getExtra() != null && !logModel.getExtra().isEmpty()
                    ? JsonUtil.toJsonString(logModel.getExtra())
                    : null;
            // 优先从已采集的原始 User-Agent 补全版本号，统一操作审计与登录审计展示粒度
            ClientAgentSnapshot agent = ClientAgentFormatUtil.resolveOrFallback(
                    logModel.getUserAgent(),
                    logModel.getBrowser(),
                    logModel.getOs()
            );

            OperateAuditCommand cmd = OperateAuditCommand.builder()
                    .eventId(UUID.randomUUID().toString())
                    .traceId(logModel.getTraceId())
                    .tenantId(effectiveTenantId)
                    .userId(userId)
                    .userName(logModel.getUserName())
                    .module(logModel.getModule())
                    .operateType(logModel.getOperateType() != null ? logModel.getOperateType().getCode() : null)
                    .description(logModel.getDescription())
                    .requestMethod(logModel.getRequestMethod())
                    .requestUrl(logModel.getRequestUrl())
                    .clientIp(logModel.getClientIp())
                    .operateLocation(logModel.getOperateLocation())
                    .browser(agent.browser())
                    .os(agent.os())
                    .requestParams(logModel.getRequestParams())
                    .responseResult(logModel.getResponseResult())
                    .status(logModel.getStatus())
                    .costTime(logModel.getCostTime())
                    .errorMsg(logModel.getErrorMsg())
                    .extraJson(extraJson)
                    .operateTime(logModel.getOperateTime())
                    .build();

            remoteAuditLogService.recordOperateLog(cmd);
        } catch (RuntimeException ex) {
            log.error("委派记录操作审计日志失败: traceId={}, tenantId={}, module={}",
                    logModel.getTraceId(), effectiveTenantId, logModel.getModule(), ex);
        }
    }

    private static Long parseLongOrDefault(String raw, Long fallback, String fieldName) {
        if (!StringUtils.hasText(raw)) {
            return fallback;
        }
        String trimmed = raw.trim();
        try {
            return Long.parseLong(trimmed);
        } catch (NumberFormatException ex) {
            log.warn("操作审计上下文数字字段解析失败，已回退默认值: field={}, raw={}", fieldName, trimmed);
            return fallback;
        }
    }
}
