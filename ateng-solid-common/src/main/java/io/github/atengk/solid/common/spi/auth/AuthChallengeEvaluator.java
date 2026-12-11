package io.github.atengk.solid.common.spi.auth;

/**
 * 登录二阶段认证挑战评估扩展点（SPI）。
 * <p>
 * 实现类可通过 Spring {@link org.springframework.core.Ordered} 或 {@link org.springframework.core.annotation.Order} 控制执行顺序，
 * 在主凭据授权策略核验通过之后、认证后置钩子与正式会话签发之前执行。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-11
 */
public interface AuthChallengeEvaluator {

    /**
     * 评估当前通过一阶段认证的主体是否需要进入二阶段交互挑战。
     *
     * @param context 本次认证挑战评估上下文
     * @return 挑战决策（无需挑战时返回 {@link AuthChallengeDecision#none()}）
     */
    AuthChallengeDecision evaluate(AuthChallengeContext context);
}
