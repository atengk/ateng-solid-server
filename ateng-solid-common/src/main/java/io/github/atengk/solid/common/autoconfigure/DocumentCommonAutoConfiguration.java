package io.github.atengk.solid.common.autoconfigure;

import io.github.atengk.solid.common.spi.document.NoopSolidDocumentService;
import io.github.atengk.solid.common.spi.document.SolidDocumentService;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * 共享公共域文档服务口默认降级自动装配，在扩展未启用或被物理裁剪时兜底提供 {@link NoopSolidDocumentService}。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@AutoConfiguration
public class DocumentCommonAutoConfiguration {

    /**
     * 注册默认的空操作文档服务门面；当存在真实实现 Bean 时自动让位。
     *
     * @return {@link NoopSolidDocumentService} 实例
     */
    @Bean
    @ConditionalOnMissingBean(SolidDocumentService.class)
    public SolidDocumentService noopSolidDocumentService() {
        return new NoopSolidDocumentService();
    }
}
