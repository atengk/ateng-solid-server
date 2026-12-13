package io.github.atengk.solid.common.autoconfigure;

import io.github.atengk.solid.common.spi.message.MessageSendService;
import io.github.atengk.solid.common.spi.message.NoopMessageSendService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * 共享公共域多通道消息发送默认降级自动装配，在扩展未启用或被物理裁剪时兜底提供 {@link NoopMessageSendService}。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@AutoConfiguration
public class MessageCommonAutoConfiguration {

    /**
     * 注册默认的空操作编程式发信门面；当存在具体实现 Bean 时自动让位。
     *
     * @return {@link NoopMessageSendService} 实例
     */
    @Bean
    @ConditionalOnMissingBean(MessageSendService.class)
    public MessageSendService noopMessageSendService() {
        return new NoopMessageSendService();
    }
}
