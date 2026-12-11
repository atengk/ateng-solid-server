package io.github.atengk.solid.common.spi.auth;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 登录二阶段认证挑战评估决策模型。
 * <p>
 * 当 {@code challengeRequired=true} 时，管理端认证内核将中断正式会话签发与后置钩子执行，
 * 并向客户端返回可消费的挑战令牌及交互指引信息。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-11
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = "challengeToken")
public class AuthChallengeDecision implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 是否需要中断当前登录并进入二阶段认证挑战
     */
    private boolean challengeRequired;

    /**
     * 挑战类型标识（如 {@code mfa}）
     */
    private String challengeType;

    /**
     * 是否需要进入强制首绑初始化引导流
     */
    private boolean setupRequired;

    /**
     * 一次性挑战令牌（仅用于二阶段回流核验，严禁打印日志）
     */
    private String challengeToken;

    /**
     * 本次挑战允许使用的二阶段核验方式集合（无可用方式时为空集合）
     */
    @Builder.Default
    private List<String> availableMethods = Collections.emptyList();

    /**
     * 挑战令牌剩余有效时长（秒）
     */
    private Long expireSeconds;

    /**
     * 扩展挑战只读附加元数据（默认为空映射）
     */
    @Builder.Default
    private Map<String, Object> metadata = Collections.emptyMap();

    /**
     * 构造明确无需二阶段挑战的放行决策对象。
     *
     * @return 放行决策实例
     */
    public static AuthChallengeDecision none() {
        return AuthChallengeDecision.builder()
                .challengeRequired(false)
                .build();
    }
}
