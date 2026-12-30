package io.github.atengk.solid.cloud.auth;

import cn.dev33.satoken.stp.StpLogic;
import io.github.atengk.boot.core.util.PasswordUtil;
import io.github.atengk.boot.oauth2.server.model.OAuth2TokenFamily;
import io.github.atengk.boot.oauth2.server.spi.OAuth2TokenStore;
import io.github.atengk.boot.oauth2.server.store.InMemoryOAuth2TokenStore;
import io.github.atengk.boot.oauth2.server.support.OAuth2TokenGenerator;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.auth.properties.SolidAuthProperties;
import io.github.atengk.solid.auth.request.UpdatePasswordRequest;
import io.github.atengk.solid.auth.service.AuthAuditSupport;
import io.github.atengk.solid.auth.service.AuthService;
import io.github.atengk.solid.auth.service.ExtensionCapabilityService;
import io.github.atengk.solid.auth.service.ProfileService;
import io.github.atengk.solid.auth.service.TenantResolutionSupport;
import io.github.atengk.solid.cloud.auth.config.ExtSsoServerDubboReferenceConfiguration;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.sso.server.api.service.RemoteSsoServerRuntimeService;
import io.github.atengk.solid.ext.sso.server.auth.listener.SsoAuthPostLogoutHook;
import io.github.atengk.solid.system.api.dto.AdminAuthUserDTO;
import io.github.atengk.solid.system.api.service.RemotePermissionService;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import org.apache.dubbo.config.annotation.DubboReference;
import org.apache.dubbo.config.spring.ReferenceBean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * {@code ateng-solid-cloud-auth} 对 {@code ext-sso-server} 的 Dubbo 消费端契约与配置围栏测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class CloudAuthExtSsoServerIntegrationTest {

    @Test
    @DisplayName("ExtSsoServerDubboReferenceConfiguration 严守零字段注入且配置 3s/零重试 ReferenceBean")
    void shouldEnforceDubboReferenceContractWithoutFieldInjection() throws NoSuchMethodException {
        Class<ExtSsoServerDubboReferenceConfiguration> cfgClass = ExtSsoServerDubboReferenceConfiguration.class;
        assertThat(cfgClass.getDeclaredFields()).isEmpty();

        Method method = cfgClass.getDeclaredMethod("remoteSsoServerRuntimeServiceReferenceBean");
        assertThat(method.getReturnType()).isEqualTo(ReferenceBean.class);
        assertThat(method.getGenericReturnType()).isInstanceOf(ParameterizedType.class);
        ParameterizedType genericType = (ParameterizedType) method.getGenericReturnType();
        assertThat(genericType.getActualTypeArguments()).containsExactly(RemoteSsoServerRuntimeService.class);

        assertThat(method.isAnnotationPresent(Bean.class)).isTrue();
        DubboReference reference = method.getAnnotation(DubboReference.class);
        assertThat(reference).isNotNull();
        assertThat(reference.check()).isFalse();
        assertThat(reference.timeout()).isEqualTo(3000);
        assertThat(reference.retries()).isZero();
    }

    @Test
    @DisplayName("cloud-auth 本地与 Nacos 模板均完整声明 EXT:SSO_SERVER_CFG 围栏且默认关闭")
    void shouldDeclareSsoServerConfigFenceDisabledByDefault() throws IOException {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        Path serverRoot = locateServerRoot();

        PropertySource<?> authBase = loadYaml(loader, "auth-base", new ClassPathResource("application.yml"));
        PropertySource<?> nacosAuth = loadYaml(
                loader,
                "nacos-auth",
                new FileSystemResource(serverRoot.resolve("deploy/nacos/ateng-solid-cloud-auth.yaml"))
        );

        for (PropertySource<?> ps : List.of(authBase, nacosAuth)) {
            assertThat(ps.getProperty("ateng.solid.ext.sso-server.enabled"))
                    .isEqualTo("${SOLID_EXT_SSO_SERVER_ENABLED:false}");
            assertThat(ps.getProperty("ateng.solid.ext.sso-server.issuer"))
                    .isEqualTo("${SOLID_EXT_SSO_SERVER_ISSUER:}");
            assertThat(ps.getProperty("ateng.solid.ext.sso-server.admin-frontend-origin"))
                    .isEqualTo("${SOLID_EXT_SSO_SERVER_ADMIN_ORIGIN:http://localhost:28000}");
            assertThat(ps.getProperty("ateng.solid.ext.sso-server.allow-insecure-http-redirect"))
                    .isEqualTo("${SOLID_EXT_SSO_SERVER_ALLOW_INSECURE_HTTP:false}");
            assertThat(ps.getProperty("ateng.solid.ext.sso-server.allowed-custom-schemes"))
                    .isEqualTo("${SOLID_EXT_SSO_SERVER_ALLOWED_CUSTOM_SCHEMES:}");
        }
    }

    @Test
    @DisplayName("多端并存单端退出不误吊销 SSO 令牌，末会话登出与自助改密均经 SsoAuthPostLogoutHook 可靠级联吊销")
    @SuppressWarnings("unchecked")
    void shouldPreserveSsoTokensOnNonFinalDeviceLogoutAndRevokeOnLastSessionOrPasswordReset() {
        Clock clock = Clock.systemUTC();
        OAuth2TokenStore tokenStore = new InMemoryOAuth2TokenStore(1_000L, clock);
        SsoAuthPostLogoutHook ssoPostLogoutHook = new SsoAuthPostLogoutHook(
                providerOf(tokenStore),
                providerOf(clock)
        );

        // 1. 预置一条处于活跃态的桌面端 OAuth2 令牌家族
        tokenStore.saveTokenFamily(OAuth2TokenFamily.builder()
                .familyId("fam-desktop-1")
                .clientId("ssocli_desktop")
                .subjectId("301")
                .tenantId("2001")
                .scopes(Set.of("openid", "profile"))
                .currentRefreshTokenHash(OAuth2TokenGenerator.hashToken("rt_desktop_1"))
                .issuedAt(Instant.now())
                .revoked(false)
                .build(), Duration.ofDays(7));

        AuthService authService = new AuthService(
                List.of(),
                new SolidAuthProperties(),
                mock(ObjectProvider.class),
                mock(RemoteUserService.class),
                mock(RemotePermissionService.class),
                mock(TenantResolutionSupport.class),
                mock(AuthAuditSupport.class),
                mock(ExtensionCapabilityService.class),
                List.of(),
                List.of(),
                List.of(ssoPostLogoutHook)
        );

        StpLogic stpLogic = mock(StpLogic.class);
        LoginUser loginUser = LoginUser.builder().userId("301").tenantId("2001").userAccount("alice").build();

        // 2. 多端并存时单端退出（仍存在剩余活跃管理端令牌）不应触发 SSO 令牌吊销
        when(stpLogic.getTokenValueListByLoginId("2001:301")).thenReturn(List.of("remaining-web-token"));
        try (MockedStatic<LoginHelper> mockedHelper = mockStatic(LoginHelper.class)) {
            mockedHelper.when(() -> LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(loginUser);
            mockedHelper.when(() -> LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("2001");
            mockedHelper.when(() -> LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(301L);
            mockedHelper.when(() -> LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(stpLogic);
            mockedHelper.when(() -> LoginHelper.buildCompositeLoginId("2001", "301")).thenReturn("2001:301");

            authService.logout("127.0.0.1", "Desktop");
        }
        assertThat(tokenStore.findTokenFamily("fam-desktop-1").isRevoked()).isFalse();

        // 3. 最后一个管理端会话退出后，必须通过 SsoAuthPostLogoutHook 立即吊销该用户活跃 SSO 令牌家族
        when(stpLogic.getTokenValueListByLoginId("2001:301")).thenReturn(List.of());
        try (MockedStatic<LoginHelper> mockedHelper = mockStatic(LoginHelper.class)) {
            mockedHelper.when(() -> LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(loginUser);
            mockedHelper.when(() -> LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("2001");
            mockedHelper.when(() -> LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(301L);
            mockedHelper.when(() -> LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(stpLogic);
            mockedHelper.when(() -> LoginHelper.buildCompositeLoginId("2001", "301")).thenReturn("2001:301");

            authService.logout("127.0.0.1", "Web");
        }
        assertThat(tokenStore.findTokenFamily("fam-desktop-1").isRevoked()).isTrue();

        // 4. 个人自助改密后必须无条件级联吊销该用户全租户活跃 SSO 令牌家族
        tokenStore.saveTokenFamily(OAuth2TokenFamily.builder()
                .familyId("fam-desktop-2")
                .clientId("ssocli_desktop")
                .subjectId("301")
                .tenantId("2001")
                .scopes(Set.of("openid", "profile"))
                .currentRefreshTokenHash(OAuth2TokenGenerator.hashToken("rt_desktop_2"))
                .issuedAt(Instant.now())
                .revoked(false)
                .build(), Duration.ofDays(7));

        RemoteUserService remoteUserService = mock(RemoteUserService.class);
        when(remoteUserService.getAuthUserById(2001L, 301L)).thenReturn(AdminAuthUserDTO.builder()
                .userId(301L)
                .tenantId(2001L)
                .username("alice")
                .passwordHash(PasswordUtil.hash("Ateng@Old2026"))
                .build());
        ProfileService profileService = new ProfileService(remoteUserService, List.of(ssoPostLogoutHook));

        UpdatePasswordRequest pwdReq = new UpdatePasswordRequest();
        pwdReq.setOldPassword("Ateng@Old2026");
        pwdReq.setNewPassword("Ateng@New2026!");
        try (MockedStatic<LoginHelper> mockedHelper = mockStatic(LoginHelper.class)) {
            mockedHelper.when(() -> LoginHelper.getTenantId(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn("2001");
            mockedHelper.when(() -> LoginHelper.getUserIdAsLong(SolidConstants.ADMIN_LOGIN_TYPE)).thenReturn(301L);
            mockedHelper.when(() -> LoginHelper.buildCompositeLoginId("2001", "301")).thenReturn("2001:301");

            profileService.updatePassword(pwdReq);
        }
        assertThat(tokenStore.findTokenFamily("fam-desktop-2").isRevoked()).isTrue();
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        lenient().when(provider.getIfAvailable()).thenReturn(bean);
        lenient().when(provider.getIfAvailable(any())).thenAnswer(inv -> {
            if (bean != null) {
                return bean;
            }
            java.util.function.Supplier<T> supplier = inv.getArgument(0);
            return supplier.get();
        });
        return provider;
    }

    private static PropertySource<?> loadYaml(
            YamlPropertySourceLoader loader,
            String name,
            org.springframework.core.io.Resource resource
    ) throws IOException {
        List<PropertySource<?>> sources = loader.load(name, resource);
        assertThat(sources).hasSize(1);
        return sources.getFirst();
    }

    private static Path locateServerRoot() {
        Path current = Path.of("").toAbsolutePath().normalize();
        for (int i = 0; i < 6 && current != null; i++) {
            if (Files.isRegularFile(current.resolve("pom.xml"))
                    && Files.isRegularFile(current.resolve("ateng-solid-cloud/pom.xml"))) {
                return current;
            }
            if (Files.isRegularFile(current.resolve("ateng-solid-server/pom.xml"))
                    && Files.isRegularFile(current.resolve("ateng-solid-server/ateng-solid-cloud/pom.xml"))) {
                return current.resolve("ateng-solid-server");
            }
            current = current.getParent();
        }
        throw new IllegalStateException("无法定位 ateng-solid-server 仓库根目录");
    }
}
