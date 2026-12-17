package io.github.atengk.solid.common.autoconfigure;

import io.github.atengk.solid.common.spi.pay.NoopPayGatewayService;
import io.github.atengk.solid.common.spi.pay.PayGatewayService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * 共享公共域支付网关口默认降级自动装配，在扩展未启用或被物理裁剪时兜底提供 {@link NoopPayGatewayService}。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@AutoConfiguration
public class PayCommonAutoConfiguration {

    /**
     * 注册默认的空操作支付网关门面；当存在真实实现 Bean 时自动让位。
     *
     * @return {@link NoopPayGatewayService} 实例
     */
    @Bean
    @ConditionalOnMissingBean(PayGatewayService.class)
    public PayGatewayService noopPayGatewayService() {
        return new NoopPayGatewayService();
    }
}
