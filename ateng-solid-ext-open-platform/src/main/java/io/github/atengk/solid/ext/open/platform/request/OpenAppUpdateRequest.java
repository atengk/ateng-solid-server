package io.github.atengk.solid.ext.open.platform.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 编辑开放平台入站应用请求（不允许变更 {@code appKey}）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Data
public class OpenAppUpdateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 应用名称
     */
    @NotBlank(message = "应用名称不能为空")
    @Size(max = 120, message = "应用名称长度不能超过 120 个字符")
    private String appName;

    /**
     * 授权 API Scope 编码列表
     */
    @NotEmpty(message = "至少授权一个开放平台 API Scope")
    private List<String> scopes;

    /**
     * 允许调用源 IP/CIDR 白名单（留空或传 null 清空限制）
     */
    @Size(max = 2000, message = "IP 白名单长度不能超过 2000 个字符")
    private String ipWhitelist;

    /**
     * 单应用每分钟请求配额上限（空值回落全局默认）
     */
    @Min(value = 1, message = "每分钟限流配额必须大于 0")
    @Max(value = 1_000_000, message = "每分钟限流配额不能超过 1000000")
    private Integer rateLimitPerMinute;

    /**
     * 应用授权过期时间（为空表示永不过期）
     */
    private LocalDateTime expireTime;

    /**
     * 备注说明
     */
    @Size(max = 500, message = "备注长度不能超过 500 个字符")
    private String remark;
}
