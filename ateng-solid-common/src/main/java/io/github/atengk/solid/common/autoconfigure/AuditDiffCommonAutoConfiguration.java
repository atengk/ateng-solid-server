package io.github.atengk.solid.common.autoconfigure;

import io.github.atengk.solid.common.spi.audit.AuditDiffService;
import io.github.atengk.solid.common.spi.audit.NoopAuditDiffService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * 共享公共域字段级变更审计默认兜底自动装配，在扩展未启用或被物理裁剪时注册 {@link NoopAuditDiffService}。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@AutoConfiguration
public class AuditDiffCommonAutoConfiguration {

    /**
     * 注册默认的空操作字段变更审计门面；当审计扩展启用并注册真实实现 Bean 时自动让位。
     *
     * @return {@link NoopAuditDiffService} 实例
     */
    @Bean
    @ConditionalOnMissingBean(AuditDiffService.class)
    public AuditDiffService noopAuditDiffService() {
        return new NoopAuditDiffService();
    }
}
