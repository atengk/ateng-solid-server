package io.github.atengk.solid.system.api.dto;

import java.io.Serial;
import java.io.Serializable;

/**
 * 面向公开场景或 C 端门店选择器的租户最小摘要传输对象（严禁携带套餐、过期时间与内部状态字段）。
 *
 * @param tenantId   租户主键
 * @param tenantCode 租户业务编码
 * @param tenantName 租户显示名称
 * @author Ateng
 * @since 2026-12-24
 */
public record TenantSummaryDTO(Long tenantId, String tenantCode, String tenantName) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
