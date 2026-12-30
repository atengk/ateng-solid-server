package io.github.atengk.solid.ext.sso.server.api;

import io.github.atengk.boot.core.code.IResultCode;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoClientRuntimeDTO;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoConsentRuntimeDTO;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoJwkPublicDTO;
import io.github.atengk.solid.ext.sso.server.api.env.ExtSsoServerEnvironmentPostProcessor;
import io.github.atengk.solid.ext.sso.server.api.event.SsoRuntimeSyncEvent;
import io.github.atengk.solid.ext.sso.server.api.properties.SolidExtSsoServerProperties;
import io.github.atengk.solid.ext.sso.server.api.result.ExtSsoServerResultCode;
import io.github.atengk.solid.ext.sso.server.api.support.SsoCustomSchemeSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.io.Serializable;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code ext-sso-server-api} 契约零私钥、错误码号段与单开关联动环境处理器单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class ExtSsoServerApiAndEnvTest {

    @Test
    @DisplayName("关闭态强制压制底座 oauth2.server.enabled=false")
    void shouldDisableFoundationWhenExtDisabled() {
        MockEnvironment env = new MockEnvironment();
        ExtSsoServerEnvironmentPostProcessor processor = new ExtSsoServerEnvironmentPostProcessor();

        processor.postProcessEnvironment(env, new SpringApplication());

        assertThat(env.getProperty("ateng.boot.oauth2.server.enabled")).isEqualTo("false");
        assertThat(env.getProperty("ateng.boot.oauth2.server.allow-custom-scheme-redirect")).isEqualTo("false");
        assertThat(env.getPropertySources().contains(
                ExtSsoServerEnvironmentPostProcessor.DEFAULTS_PROPERTY_SOURCE_NAME)).isTrue();
    }

    @Test
    @DisplayName("开启态注入校准后的安全默认值且不覆盖高优先级显式配置")
    void shouldInjectCalibratedDefaultsWhenEnabledWithAddLastPrecedence() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("ateng.solid.ext.sso-server.enabled", "true")
                .withProperty("ateng.solid.ext.sso-server.issuer", "https://sso.example.com/")
                .withProperty("ateng.solid.ext.sso-server.admin-frontend-origin", "https://admin.example.com///");
        env.getPropertySources().addFirst(new MapPropertySource("override",
                Map.of("ateng.boot.oauth2.server.token.access-token-ttl", "30m")));

        new ExtSsoServerEnvironmentPostProcessor().postProcessEnvironment(env, new SpringApplication());

        assertThat(env.getProperty("ateng.boot.oauth2.server.enabled")).isEqualTo("true");
        assertThat(env.getProperty("ateng.boot.oauth2.server.allow-custom-scheme-redirect")).isEqualTo("false");
        assertThat(env.getProperty("ateng.boot.oauth2.server.issuer")).isEqualTo("https://sso.example.com");
        assertThat(env.getProperty("ateng.boot.oauth2.server.consent-page-url"))
                .isEqualTo("https://admin.example.com/sso/consent");
        assertThat(env.getProperty("ateng.boot.oauth2.server.logout.revocation-scope")).isEqualTo("ALL_CLIENTS");
        assertThat(env.getProperty("ateng.boot.oauth2.server.logout.logout-primary-session")).isEqualTo("false");
        assertThat(env.getProperty("ateng.boot.oauth2.server.jwk.auto-generate-dev-key")).isEqualTo("false");
        assertThat(env.getProperty("ateng.boot.oauth2.server.custom-scope-claims.openid[0]")).isEqualTo("tenant_id");
        assertThat(env.getProperty("ateng.boot.oauth2.server.custom-scope-claims.openid[1]")).isEqualTo("tenant_code");
        assertThat(env.getProperty("ateng.boot.oauth2.server.token.access-token-ttl")).isEqualTo("30m");
    }

    @Test
    @DisplayName("错误码枚举覆盖 122001~122020 且实现 IResultCode")
    void shouldDeclareResultCodeRange() {
        assertThat(IResultCode.class.isAssignableFrom(ExtSsoServerResultCode.class)).isTrue();
        List<Integer> codes = Arrays.stream(ExtSsoServerResultCode.values())
                .map(ExtSsoServerResultCode::getCode)
                .toList();
        assertThat(codes).hasSize(20)
                .allMatch(code -> code >= 122001 && code <= 122020)
                .doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("全部跨服 DTO 均实现 Serializable 且不包含私钥或密钥哈希字段")
    void shouldKeepAllDtosSerializableAndZeroSecret() {
        List<Class<?>> dtoClasses = List.of(
                SsoClientRuntimeDTO.class,
                SsoJwkPublicDTO.class,
                SsoConsentRuntimeDTO.class,
                SsoRuntimeSyncEvent.class
        );
        for (Class<?> clazz : dtoClasses) {
            assertThat(Serializable.class).isAssignableFrom(clazz);
            for (Field field : clazz.getDeclaredFields()) {
                String lower = field.getName().toLowerCase();
                assertThat(lower).doesNotContain("privatekey");
                assertThat(lower).doesNotContain("secrethash");
                assertThat(lower).doesNotContain("clientsecret");
            }
        }
    }

    @Test
    @DisplayName("受控自定义 Scheme 白名单自动推导底座开关，高危协议与非法语法在启动期以 122020 Fail-Fast 阻断")
    void shouldDeriveAllowCustomSchemeRedirectAndFailFastOnForbiddenOrInvalidSchemes() {
        assertThat(SsoCustomSchemeSupport.PERMANENTLY_FORBIDDEN_SCHEMES).hasSize(23);

        // 1. 合法白名单自动推导底座 allow-custom-scheme-redirect=true，且支持高优先级显式覆写
        MockEnvironment optInEnv = new MockEnvironment()
                .withProperty("ateng.solid.ext.sso-server.enabled", "true")
                .withProperty("ateng.solid.ext.sso-server.allowed-custom-schemes", "solid-desktop, TAURI ");
        new ExtSsoServerEnvironmentPostProcessor().postProcessEnvironment(optInEnv, new SpringApplication());
        assertThat(optInEnv.getProperty("ateng.boot.oauth2.server.allow-custom-scheme-redirect")).isEqualTo("true");

        MockEnvironment overriddenEnv = new MockEnvironment()
                .withProperty("ateng.solid.ext.sso-server.enabled", "true")
                .withProperty("ateng.solid.ext.sso-server.allowed-custom-schemes", "solid-desktop");
        overriddenEnv.getPropertySources().addFirst(new MapPropertySource("explicit-override",
                Map.of("ateng.boot.oauth2.server.allow-custom-scheme-redirect", "false")));
        new ExtSsoServerEnvironmentPostProcessor().postProcessEnvironment(overriddenEnv, new SpringApplication());
        assertThat(overriddenEnv.getProperty("ateng.boot.oauth2.server.allow-custom-scheme-redirect"))
                .isEqualTo("false");

        // 2. 属性对象规范化返回小写去重白名单
        SolidExtSsoServerProperties props = new SolidExtSsoServerProperties();
        assertThat(props.resolveNormalizedAllowedCustomSchemes()).isEmpty();
        props.setAllowedCustomSchemes(List.of("Solid-Desktop", "TAURI"));
        assertThat(props.resolveNormalizedAllowedCustomSchemes()).containsExactly("solid-desktop", "tauri");

        // 3. 高危协议、标准 Web 协议与非法 RFC 3986 语法一律启动期 122020 Fail-Fast 阻断
        for (String invalid : List.of("javascript", "file", "data", "solid-desktop,vbscript",
                "http", "https", "123bad", "solid_desktop", "tauri://")) {
            MockEnvironment badEnv = new MockEnvironment()
                    .withProperty("ateng.solid.ext.sso-server.enabled", "true")
                    .withProperty("ateng.solid.ext.sso-server.allowed-custom-schemes", invalid);
            assertThatThrownBy(() -> new ExtSsoServerEnvironmentPostProcessor()
                    .postProcessEnvironment(badEnv, new SpringApplication()))
                    .as("非法或高危协议 %s 必须以 122020 阻断", invalid)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("[122020]");
        }
    }

    @Test
    @DisplayName("配置属性规范化辅助方法正确裁剪末尾斜杠")
    void shouldTrimOriginAndIssuerSlashes() {
        SolidExtSsoServerProperties props = new SolidExtSsoServerProperties();
        props.setAdminFrontendOrigin("https://admin.example.com// ");
        props.setIssuer("https://sso.example.com/// ");

        assertThat(props.resolveTrimmedAdminOrigin()).isEqualTo("https://admin.example.com");
        assertThat(props.resolveTrimmedIssuer()).isEqualTo("https://sso.example.com");
    }
}
