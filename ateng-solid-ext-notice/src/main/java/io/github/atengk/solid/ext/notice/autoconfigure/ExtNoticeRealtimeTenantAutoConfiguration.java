package io.github.atengk.solid.ext.notice.autoconfigure;

import io.github.atengk.boot.realtime.auth.DefaultRealtimeTenantResolver;
import io.github.atengk.boot.realtime.auth.RealtimeHandshakeContext;
import io.github.atengk.boot.realtime.auth.RealtimeTenantResolver;
import io.github.atengk.boot.realtime.properties.RealtimeProperties;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.util.StringUtils;

/**
 * 通知 SSE 实时流租户隔离自动配置：
 * 在底座 {@code AtengRealtimeAutoConfiguration} 之前装配自定义的 {@link RealtimeTenantResolver}，
 * 强制通知实时流（{@code /admin/ext/notice/stream}）锁定登录主体原始归属租户 {@code originTenantId}，
 * 避免平台超管携带 {@code X-Tenant-Id} 跨租户观察态请求头接入 SSE 时被错误归类到被观察租户。
 *
 * @author Ateng
 * @since 2026-12-11
 */
@AutoConfiguration(beforeName = "io.github.atengk.boot.realtime.autoconfigure.AtengRealtimeAutoConfiguration")
@ConditionalOnClass(RealtimeTenantResolver.class)
@ConditionalOnProperty(prefix = "ateng.solid.ext.notice", name = "enabled", havingValue = "true")
public class ExtNoticeRealtimeTenantAutoConfiguration {

    /**
     * 注册通知 SSE 归属租户锁定解析器：命中通知流端点时无视 {@code X-Tenant-Id} 切换头直接锁定 {@code originTenantId}，
     * 其余实时端点仍委托底座 {@link DefaultRealtimeTenantResolver} 处理。
     *
     * @param realtimePropertiesProvider 底座实时配置提供器
     * @param applicationContext         Spring 应用上下文
     * @return 实时租户解析器
     */
    @Bean
    @ConditionalOnMissingBean(RealtimeTenantResolver.class)
    @ConditionalOnProperty(prefix = "ateng.solid.ext.notice", name = "realtime-enabled", havingValue = "true")
    public RealtimeTenantResolver extNoticeRealtimeTenantResolver(
            ObjectProvider<RealtimeProperties> realtimePropertiesProvider,
            ApplicationContext applicationContext
    ) {
        return new NoticeOwnerTenantLockingResolver(realtimePropertiesProvider, applicationContext);
    }

    /**
     * 通知个人收件箱 SSE 端点归属租户锁定解析器。
     */
    static final class NoticeOwnerTenantLockingResolver implements RealtimeTenantResolver {

        private final ObjectProvider<RealtimeProperties> realtimePropertiesProvider;
        private final ApplicationContext applicationContext;
        private volatile DefaultRealtimeTenantResolver fallbackDelegate;

        NoticeOwnerTenantLockingResolver(
                ObjectProvider<RealtimeProperties> realtimePropertiesProvider,
                ApplicationContext applicationContext
        ) {
            this.realtimePropertiesProvider = realtimePropertiesProvider;
            this.applicationContext = applicationContext;
        }

        @Override
        public Long resolveTenantId(
                RealtimeHandshakeContext context,
                String loginType,
                Object loginId,
                Long originTenantId,
                Object rawLoginUser
        ) {
            if (isNoticeStreamEndpoint(context)) {
                return originTenantId;
            }
            return resolveFallbackDelegate().resolveTenantId(context, loginType, loginId, originTenantId, rawLoginUser);
        }

        private boolean isNoticeStreamEndpoint(RealtimeHandshakeContext context) {
            if (context == null) {
                return false;
            }
            String noticePath = resolveNoticeStreamPath();
            String endpointPath = context.getEndpointPath();
            if (StringUtils.hasText(endpointPath) && noticePath.equals(endpointPath.trim())) {
                return true;
            }
            HttpServletRequest servletRequest = context.getServletRequest();
            if (servletRequest != null) {
                String servletPath = servletRequest.getServletPath();
                if (StringUtils.hasText(servletPath) && noticePath.equals(servletPath.trim())) {
                    return true;
                }
                String requestUri = servletRequest.getRequestURI();
                if (StringUtils.hasText(requestUri) && requestUri.trim().endsWith(noticePath)) {
                    return true;
                }
            }
            return false;
        }

        private String resolveNoticeStreamPath() {
            RealtimeProperties properties = realtimePropertiesProvider.getIfAvailable();
            if (properties != null && properties.getSse() != null
                    && StringUtils.hasText(properties.getSse().getPath())) {
                return properties.getSse().getPath().trim();
            }
            return ExtNoticeAutoConfiguration.DEFAULT_SSE_STREAM_PATH;
        }

        private DefaultRealtimeTenantResolver resolveFallbackDelegate() {
            DefaultRealtimeTenantResolver delegate = this.fallbackDelegate;
            if (delegate == null) {
                RealtimeProperties properties = realtimePropertiesProvider.getIfAvailable();
                delegate = new DefaultRealtimeTenantResolver(properties, applicationContext);
                this.fallbackDelegate = delegate;
            }
            return delegate;
        }
    }
}
