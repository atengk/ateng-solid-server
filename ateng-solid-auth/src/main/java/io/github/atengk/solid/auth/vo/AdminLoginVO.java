package io.github.atengk.solid.auth.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.List;

/**
 * 管理端登录成功会话凭据与生效租户摘要视图对象。
 *
 * @author Ateng
 * @since 2026-11-25
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = {"tokenValue", "mfaChallengeToken", "mfaRecoveryCodes"})
public class AdminLoginVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 认证请求头名称（固定为 {@code satoken-admin}）
     */
    private String tokenName;

    /**
     * 签发的管理端访问令牌
     */
    private String tokenValue;

    /**
     * 令牌剩余有效期（秒，{@code -1} 表示永不过期）
     */
    @JsonFormat(shape = JsonFormat.Shape.NUMBER)
    private long expireIn;

    /**
     * 当前生效租户主键（JSON 序列化为字符串）
     */
    private Long tenantId;

    /**
     * 当前生效租户名称
     */
    private String tenantName;

    /**
     * 是否需要进入二阶段 MFA 认证挑战（为 {@code true} 时暂未签发正式访问令牌）
     */
    private boolean mfaRequired;

    /**
     * 是否需要进入强制首绑 MFA 初始化引导流
     */
    private boolean mfaSetupRequired;

    /**
     * 一次性二阶段 MFA 挑战令牌（仅用于挑战回流核验，严禁打印日志）
     */
    private String mfaChallengeToken;

    /**
     * 本次挑战允许使用的二阶段 MFA 核验方式集合
     */
    @Builder.Default
    private List<String> mfaMethods = Collections.emptyList();

    /**
     * 二阶段 MFA 挑战令牌有效期（秒）
     */
    private Long mfaChallengeExpireSeconds;

    /**
     * 仅在强制首绑确认成功并合流签发正式会话时一次性返回的 8 组明文紧急恢复码（其余场景恒为 {@code null}）
     */
    private List<String> mfaRecoveryCodes;
}
