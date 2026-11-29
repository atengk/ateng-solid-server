package io.github.atengk.solid.system.service.remote;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.concurrent.ConcurrentLruCache;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.model.UserAgentInfo;
import io.github.atengk.boot.core.util.UserAgentUtil;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.LogStatusEnum;
import io.github.atengk.solid.common.event.LoginAuditEvent;
import io.github.atengk.solid.system.api.command.LoginAuditCommand;
import io.github.atengk.solid.system.api.command.OperateAuditCommand;
import io.github.atengk.solid.system.api.service.RemoteAuditLogService;
import io.github.atengk.solid.system.entity.SysLoginLog;
import io.github.atengk.solid.system.entity.SysOperLog;
import io.github.atengk.solid.system.entity.SysUser;
import io.github.atengk.solid.system.mapper.SysLoginLogMapper;
import io.github.atengk.solid.system.mapper.SysOperLogMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.support.AdaptiveRedisSupport;
import io.github.atengk.solid.system.support.SystemContextSupport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;

/**
 * 审计日志跨模块远程落库服务实现：负责基于 {@code eventId} 的登录/操作审计幂等落库、
 * User-Agent 解析、脱离上下文真实操作人回查与 SQL/堆栈脱敏。
 *
 * @author Ateng
 * @since 2026-11-25
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RemoteAuditLogServiceImpl implements RemoteAuditLogService {

    /**
     * 登录审计事件领域相对幂等键前缀（受 {@code ateng.boot.redis.key-prefix} 托管，默认物理键 {@code solid:idempotent:audit:login:{eventId}}）
     */
    public static final String LOGIN_EVENT_IDEMPOTENT_PREFIX = "audit:login:";

    /**
     * 操作审计事件领域相对幂等键前缀（受 {@code ateng.boot.redis.key-prefix} 托管，默认物理键 {@code solid:idempotent:audit:operate:{eventId}}）
     */
    public static final String OPERATE_EVENT_IDEMPOTENT_PREFIX = "audit:operate:";

    private static final Duration EVENT_IDEMPOTENT_TTL = Duration.ofHours(24);
    private static final int MAX_SHORT_COL_LEN = 64;
    private static final int MAX_METHOD_LEN = 16;
    private static final int MAX_LOGIN_TYPE_LEN = 32;
    private static final int MAX_LOC_LEN = 128;
    private static final int MAX_DESC_LEN = 255;
    private static final int MAX_MSG_LEN = 500;
    private static final int MAX_URL_LEN = 500;
    private static final int MAX_TEXT_COL_LEN = 16_000;

    private final SysLoginLogMapper sysLoginLogMapper;
    private final SysOperLogMapper sysOperLogMapper;
    private final SysUserMapper sysUserMapper;
    private final TransactionTemplate transactionTemplate;
    private final AdaptiveRedisSupport adaptiveRedisSupport;

    private final ConcurrentLruCache<String, Boolean> localProcessedEvents = new ConcurrentLruCache<>(
            AdaptiveRedisSupport.DEFAULT_LOCAL_MAX_CAPACITY,
            EVENT_IDEMPOTENT_TTL
    );

    private final ConcurrentLruCache<String, Boolean> localProcessedOperateEvents = new ConcurrentLruCache<>(
            AdaptiveRedisSupport.DEFAULT_LOCAL_MAX_CAPACITY,
            EVENT_IDEMPOTENT_TTL
    );

    /**
     * 构建登录审计事件的领域相对幂等键。
     *
     * @param eventId 领域事件唯一标识
     * @return 规范化后的相对幂等键；输入为空白时返回 {@code null}
     */
    public static String buildEventIdempotentKey(String eventId) {
        if (!StringUtils.hasText(eventId)) {
            return null;
        }
        return LOGIN_EVENT_IDEMPOTENT_PREFIX + eventId.trim();
    }

    /**
     * 构建操作审计事件的领域相对幂等键。
     *
     * @param eventId 操作审计事件唯一标识
     * @return 规范化后的相对幂等键；输入为空白时返回 {@code null}
     */
    public static String buildOperateEventIdempotentKey(String eventId) {
        if (!StringUtils.hasText(eventId)) {
            return null;
        }
        return OPERATE_EVENT_IDEMPOTENT_PREFIX + eventId.trim();
    }

    @Override
    public void recordLoginAudit(LoginAuditCommand cmd) {
        if (cmd == null) {
            return;
        }
        String eventKey = buildEventIdempotentKey(cmd.getEventId());
        if (eventKey == null) {
            persistLoginAudit(cmd);
            return;
        }
        boolean executed = adaptiveRedisSupport.executeIdempotent(
                eventKey,
                EVENT_IDEMPOTENT_TTL,
                true,
                () -> persistLoginAudit(cmd),
                localProcessedEvents
        );
        if (!executed) {
            log.debug("登录审计事件已幂等消费，跳过重复落库: eventId={}", cmd.getEventId().trim());
        }
    }

    @Override
    public void recordOperateLog(OperateAuditCommand cmd) {
        if (cmd == null) {
            return;
        }
        String eventKey = buildOperateEventIdempotentKey(cmd.getEventId());
        try {
            if (eventKey == null) {
                persistOperateLog(cmd);
                return;
            }
            boolean executed = adaptiveRedisSupport.executeIdempotent(
                    eventKey,
                    EVENT_IDEMPOTENT_TTL,
                    true,
                    () -> persistOperateLog(cmd),
                    localProcessedOperateEvents
            );
            if (!executed) {
                log.debug("操作审计事件已幂等消费，跳过重复落库: eventId={}", cmd.getEventId().trim());
            }
        } catch (RuntimeException ex) {
            log.error("操作审计日志落库失败: traceId={}, tenantId={}, module={}",
                    cmd.getTraceId(), cmd.getTenantId(), cmd.getModule(), ex);
        }
    }

    int localDedupSize() {
        return localProcessedEvents.size();
    }

    int localOperateDedupSize() {
        return localProcessedOperateEvents.size();
    }

    private void persistOperateLog(OperateAuditCommand cmd) {
        Long effectiveTenantId = cmd.getTenantId() != null ? cmd.getTenantId() : SolidConstants.PLATFORM_TENANT_ID;
        TenantContextHolder.runWithTenant(effectiveTenantId, () ->
                DataPermissionContextHolder.runWithoutPermission(() ->
                        transactionTemplate.executeWithoutResult(tx -> {
                            String resolvedUserName = resolveRealUsername(
                                    effectiveTenantId, cmd.getUserId(), cmd.getUserName());
                            SysOperLog entity = buildOperateLogEntity(cmd, effectiveTenantId, resolvedUserName);
                            sysOperLogMapper.insert(entity);
                        })
                )
        );
    }

    private String resolveRealUsername(Long effectiveTenantId, Long userId, String fallbackUserName) {
        if (userId != null) {
            String username = sysUserMapper.selectUsernameById(userId);
            // 平台超管通过 X-Tenant-Id 切换至普通租户视角操作时，其用户记录归属平台租户 0
            if (!StringUtils.hasText(username) && !SolidConstants.PLATFORM_TENANT_ID.equals(effectiveTenantId)) {
                username = TenantContextHolder.runWithTenant(
                        SolidConstants.PLATFORM_TENANT_ID,
                        () -> sysUserMapper.selectUsernameById(userId)
                );
            }
            if (StringUtils.hasText(username)) {
                return username.trim();
            }
        }
        return SystemContextSupport.trimToNull(fallbackUserName);
    }

    private static SysOperLog buildOperateLogEntity(
            OperateAuditCommand cmd,
            Long effectiveTenantId,
            String resolvedUserName
    ) {
        SysOperLog entity = new SysOperLog();
        entity.setTenantId(effectiveTenantId);
        entity.setTraceId(SystemContextSupport.truncate(cmd.getTraceId(), MAX_SHORT_COL_LEN));
        entity.setUserId(cmd.getUserId());
        entity.setUserName(SystemContextSupport.truncate(resolvedUserName, MAX_SHORT_COL_LEN));
        String module = SystemContextSupport.truncate(cmd.getModule(), MAX_SHORT_COL_LEN);
        entity.setModule(module != null ? module : "");
        entity.setOperateType(cmd.getOperateType() != null
                ? cmd.getOperateType()
                : OperateTypeEnum.OTHER.getCode());
        entity.setDescription(SystemContextSupport.truncate(cmd.getDescription(), MAX_DESC_LEN));
        entity.setRequestMethod(SystemContextSupport.truncate(cmd.getRequestMethod(), MAX_METHOD_LEN));
        entity.setRequestUrl(SystemContextSupport.truncate(cmd.getRequestUrl(), MAX_URL_LEN));
        entity.setClientIp(SystemContextSupport.truncate(cmd.getClientIp(), MAX_SHORT_COL_LEN));
        entity.setOperateLocation(SystemContextSupport.truncate(cmd.getOperateLocation(), MAX_LOC_LEN));
        entity.setBrowser(SystemContextSupport.truncate(cmd.getBrowser(), MAX_SHORT_COL_LEN));
        entity.setOs(SystemContextSupport.truncate(cmd.getOs(), MAX_SHORT_COL_LEN));
        entity.setRequestParams(SystemContextSupport.truncate(cmd.getRequestParams(), MAX_TEXT_COL_LEN));
        entity.setResponseResult(SystemContextSupport.truncate(cmd.getResponseResult(), MAX_TEXT_COL_LEN));
        entity.setStatus(cmd.getStatus() != null ? cmd.getStatus() : LogStatusEnum.SUCCESS.getCode());
        entity.setCostTime(cmd.getCostTime() != null ? cmd.getCostTime() : 0L);
        entity.setErrorMsg(SystemContextSupport.sanitizeAuditErrorMsg(cmd.getErrorMsg()));
        entity.setExtraJson(SystemContextSupport.truncate(cmd.getExtraJson(), MAX_TEXT_COL_LEN));
        entity.setOperateTime(cmd.getOperateTime() != null ? cmd.getOperateTime() : LocalDateTime.now());
        return entity;
    }

    private void persistLoginAudit(LoginAuditCommand cmd) {
        Long effectiveTenantId = cmd.getTenantId() != null ? cmd.getTenantId() : SolidConstants.PLATFORM_TENANT_ID;
        LocalDateTime loginTime = cmd.getOccurredAt() != null ? cmd.getOccurredAt() : LocalDateTime.now();
        UserAgentInfo uaInfo = UserAgentUtil.parse(cmd.getUserAgent());
        String browser = formatClientMetric(uaInfo.browser(), uaInfo.browserVersion());
        String os = formatClientMetric(uaInfo.os(), uaInfo.osVersion());
        String clientIp = truncate(cmd.getClientIp(), MAX_SHORT_COL_LEN);
        Integer status = cmd.getStatus() != null ? cmd.getStatus() : LogStatusEnum.FAIL.getCode();

        TenantContextHolder.runWithTenant(effectiveTenantId, () -> transactionTemplate.executeWithoutResult(tx -> {
            SysLoginLog loginLog = new SysLoginLog();
            loginLog.setTenantId(effectiveTenantId);
            loginLog.setTraceId(truncate(cmd.getTraceId(), MAX_SHORT_COL_LEN));
            loginLog.setUsername(truncateOrEmpty(cmd.getUsername(), MAX_SHORT_COL_LEN));
            loginLog.setLoginType(truncateOrDefault(
                    cmd.getLoginType(), MAX_LOGIN_TYPE_LEN, SolidConstants.ADMIN_LOGIN_TYPE));
            loginLog.setClientIp(clientIp);
            loginLog.setBrowser(truncate(browser, MAX_SHORT_COL_LEN));
            loginLog.setOs(truncate(os, MAX_SHORT_COL_LEN));
            loginLog.setStatus(status);
            loginLog.setMsg(truncate(cmd.getMessage(), MAX_MSG_LEN));
            loginLog.setLoginTime(loginTime);
            sysLoginLogMapper.insert(loginLog);

            if (shouldUpdateLastLogin(cmd, status)) {
                sysUserMapper.update(
                        new SysUser(),
                        Wrappers.<SysUser>lambdaUpdate()
                                .eq(SysUser::getTenantId, effectiveTenantId)
                                .eq(SysUser::getId, cmd.getUserId())
                                .set(SysUser::getLoginIp, clientIp)
                                .set(SysUser::getLoginDate, loginTime)
                );
            }
        }));
    }

    private static boolean shouldUpdateLastLogin(LoginAuditCommand cmd, Integer status) {
        if (!LogStatusEnum.SUCCESS.getCode().equals(status) || cmd.getUserId() == null) {
            return false;
        }
        String normalizedAction = StringUtils.hasText(cmd.getAction()) ? cmd.getAction().trim() : null;
        return normalizedAction == null || LoginAuditEvent.ACTION_LOGIN.equalsIgnoreCase(normalizedAction);
    }

    private static String formatClientMetric(String name, String version) {
        if (!StringUtils.hasText(name)) {
            return UserAgentInfo.UNKNOWN;
        }
        String cleanName = name.trim();
        if (!StringUtils.hasText(version) || UserAgentInfo.UNKNOWN.equalsIgnoreCase(version.trim())) {
            return cleanName;
        }
        return cleanName + " " + version.trim();
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() <= maxLength ? trimmed : trimmed.substring(0, maxLength);
    }

    private static String truncateOrEmpty(String value, int maxLength) {
        return value == null ? "" : truncate(value, maxLength);
    }

    private static String truncateOrDefault(String value, int maxLength, String fallback) {
        return StringUtils.hasText(value) ? truncate(value, maxLength) : fallback;
    }
}
