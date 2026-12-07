package io.github.atengk.solid.auth.service;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.auth.result.AuthResultCode;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.auth.AuthGrantCommand;
import io.github.atengk.solid.system.api.dto.TenantAuthDTO;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.regex.Pattern;

/**
 * 认证域租户解析与可用性校验协作者：兼容 {@code tenantCode} 与 {@code X-Tenant-Id} 请求头两种登录入口参数，并复用至登录校验与失败审计兜底。
 *
 * @author Ateng
 * @since 2026-11-25
 */
@Component
@RequiredArgsConstructor
public class TenantResolutionSupport {

    private static final String DEFAULT_TENANT_NAME = "平台默认租户";
    private static final Pattern TENANT_CODE_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{4,32}$");

    private final SolidTenantProperties tenantProperties;
    private final RemoteTenantService remoteTenantService;

    /**
     * 指示当前是否开启 SaaS 多租户模式。
     *
     * @return 开启多租户模式返回 {@code true}
     */
    public boolean isMultiTenantEnabled() {
        return tenantProperties != null && tenantProperties.isEnabled();
    }

    /**
     * 解析并校验目标登录租户是否可用；优先匹配显式传入的 {@code tenantCode}，空白时兼容识别 {@code X-Tenant-Id} 请求头，均为空时回退默认租户 {@code 000000}。
     *
     * @param command 认证授权指令
     * @return 可用租户摘要信息
     * @throws BusinessException 租户不存在、已停用、已过期或格式非法时抛出 {@code 101005}
     */
    public TenantAuthDTO resolveAvailableTenant(AuthGrantCommand command) {
        String tenantCode = command != null ? command.getTenantCode() : null;
        String tenantIdHeader = command != null ? command.getTenantIdHeader() : null;
        return resolveAvailableTenant(tenantCode, tenantIdHeader);
    }

    /**
     * 基于原始租户编码与请求头标识解析并校验可用租户（供非 {@link AuthGrantCommand} 前置入口与 {@link io.github.atengk.solid.common.spi.auth.AuthKernelSupport} 复用）。
     *
     * @param tenantCode     请求参数中的租户业务编码（可空）
     * @param tenantIdHeader 请求头 {@code X-Tenant-Id}（可空）
     * @return 可用租户摘要信息
     * @throws BusinessException 租户不存在、已停用、已过期或格式非法时抛出 {@code 101005}
     */
    public TenantAuthDTO resolveAvailableTenant(String tenantCode, String tenantIdHeader) {
        if (!isMultiTenantEnabled()) {
            return resolveSingleTenantDefault();
        }

        TenantAuthDTO tenant = lookupTenant(tenantCode, tenantIdHeader);
        if (tenant == null || !tenant.isAvailableAt(LocalDateTime.now())) {
            throw new BusinessException(AuthResultCode.TENANT_UNAVAILABLE);
        }
        return tenant;
    }

    /**
     * 为失败审计日志解析目标租户主键，未命中或异常时安全兜底为平台默认租户 {@code 0L}。
     *
     * @param command 认证授权指令
     * @return 目标租户主键（未解析出时返回 {@code 0L}）
     */
    public Long resolveTenantIdForAudit(AuthGrantCommand command) {
        if (!isMultiTenantEnabled() || command == null) {
            return SolidConstants.PLATFORM_TENANT_ID;
        }
        TenantAuthDTO tenant = lookupTenant(command.getTenantCode(), command.getTenantIdHeader());
        return tenant != null && tenant.getTenantId() != null
                ? tenant.getTenantId()
                : SolidConstants.PLATFORM_TENANT_ID;
    }

    private TenantAuthDTO resolveSingleTenantDefault() {
        TenantAuthDTO platformTenant = remoteTenantService.getTenantById(SolidConstants.PLATFORM_TENANT_ID);
        if (platformTenant == null) {
            return TenantAuthDTO.builder()
                    .tenantId(SolidConstants.PLATFORM_TENANT_ID)
                    .tenantCode(SolidConstants.DEFAULT_TENANT_CODE)
                    .tenantName(DEFAULT_TENANT_NAME)
                    .status(CommonStatusEnum.NORMAL.getCode())
                    .build();
        }
        if (!platformTenant.isAvailableAt(LocalDateTime.now())) {
            throw new BusinessException(AuthResultCode.TENANT_UNAVAILABLE);
        }
        return platformTenant;
    }

    private TenantAuthDTO lookupTenant(String tenantCode, String tenantIdHeader) {
        if (StringUtils.hasText(tenantCode)) {
            String normalizedCode = tenantCode.trim();
            if (!TENANT_CODE_PATTERN.matcher(normalizedCode).matches()) {
                return null;
            }
            return remoteTenantService.getTenantByCode(normalizedCode);
        }
        if (StringUtils.hasText(tenantIdHeader)) {
            Long parsedId = AuthContextSupport.parseLongOrNull(tenantIdHeader);
            return parsedId != null && parsedId >= 0L ? remoteTenantService.getTenantById(parsedId) : null;
        }
        return remoteTenantService.getTenantByCode(SolidConstants.DEFAULT_TENANT_CODE);
    }
}
