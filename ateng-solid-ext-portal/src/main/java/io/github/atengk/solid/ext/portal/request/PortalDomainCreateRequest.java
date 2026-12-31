package io.github.atengk.solid.ext.portal.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/**
 * 管理端新增门户独立绑定域名请求参数。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
public class PortalDomainCreateRequest {

    /**
     * 待绑定标准 FQDN 域名（如 {@code www.example.com}）
     */
    @NotBlank(message = "绑定域名不能为空")
    @Size(max = 255, message = "域名长度不能超过 255 个字符")
    private String domain;

    /**
     * 是否立即设为主域名（首个绑定域名自动为主域名）
     */
    private Boolean primary;

    /**
     * 备注说明
     */
    @Size(max = 255, message = "备注长度不能超过 255 个字符")
    private String remark;
}
