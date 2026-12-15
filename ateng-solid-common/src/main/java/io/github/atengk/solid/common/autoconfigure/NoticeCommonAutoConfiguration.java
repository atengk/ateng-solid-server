package io.github.atengk.solid.common.autoconfigure;

import io.github.atengk.solid.common.spi.notice.NoopNoticeSendService;
import io.github.atengk.solid.common.spi.notice.NoticeSendService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * 共享公共域站内通知发送口默认降级自动装配，在通知中心未启用或被物理裁剪时兜底提供 {@link NoopNoticeSendService}。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@AutoConfiguration
public class NoticeCommonAutoConfiguration {

    /**
     * 注册默认的空操作站内通知发送门面；当 {@code ext-notice} 或自定义实现存在时自动让位。
     *
     * @return {@link NoopNoticeSendService} 实例
     */
    @Bean
    @ConditionalOnMissingBean(NoticeSendService.class)
    public NoticeSendService noopNoticeSendService() {
        return new NoopNoticeSendService();
    }
}
