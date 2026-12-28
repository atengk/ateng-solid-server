package io.github.atengk.solid.common.spi.member;

/**
 * 纯 Java 会员注销前置阻断口 SPI。
 * <p>
 * 供商城等下游交易或履约扩展在不与 {@code ext-member} 产生编译耦合的前提下，
 * 在 C 端会员执行即时自助注销前拦截存在未完结订单、售后或其他在途资产的请求；
 * 当容器未装配任何实现时（如单独裁剪掉商城扩展）默认放行注销。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-28
 */
public interface MemberAccountDeletionGuard {

    /**
     * 检查目标租户下指定会员当前是否允许执行即时自助注销。
     *
     * @param tenantId 目标租户主键ID
     * @param memberId 目标会员主键ID
     * @return 校验结果（返回 {@link MemberDeletionBlockResult#blocked(String)} 时立即中止注销）
     */
    MemberDeletionBlockResult checkCanDelete(Long tenantId, Long memberId);
}
