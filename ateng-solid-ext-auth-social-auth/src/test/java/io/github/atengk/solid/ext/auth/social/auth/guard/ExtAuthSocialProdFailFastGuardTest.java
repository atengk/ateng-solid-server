package io.github.atengk.solid.ext.auth.social.auth.guard;

import io.github.atengk.boot.social.config.OidcAppConfig;
import io.github.atengk.boot.social.config.WecomAppConfig;
import io.github.atengk.boot.social.properties.AtengSocialProperties;
import io.github.atengk.boot.social.state.InMemorySocialStateStore;
import io.github.atengk.boot.social.state.SocialStateStore;
import io.github.atengk.boot.social.template.SocialAuthTemplate;
import io.github.atengk.solid.ext.auth.social.auth.properties.SolidExtAuthSocialProperties;
import io.github.atengk.solid.ext.auth.social.auth.store.InMemorySocialTicketStore;
import io.github.atengk.solid.ext.auth.social.auth.store.SocialTicketStore;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * {@link ExtAuthSocialProdFailFastGuard} 生产环境启动期 6 项硬阻断巡检单元测试。
 *
 * @author Ateng
 * @since 2026-12-08
 */
class ExtAuthSocialProdFailFastGuardTest {

    @Test
    @DisplayName("非 prod 或扩展关闭态应当静默放行，prod 全合规态应当通过")
    void shouldPassNonProdDisabledAndCompliantProd() {
        SolidExtAuthSocialProperties disabledProps = new SolidExtAuthSocialProperties();
        MockEnvironment prodEnv = new MockEnvironment().withProperty("dummy", "1");
        prodEnv.setActiveProfiles("prod");
        StaticListableBeanFactory emptyFactory = new StaticListableBeanFactory();

        ExtAuthSocialProdFailFastGuard disabledGuard = createGuard(disabledProps, prodEnv, emptyFactory);
        assertThatCode(disabledGuard::validate).doesNotThrowAnyException();

        SolidExtAuthSocialProperties compliantProps = buildCompliantProdProperties();
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        assertThatCode(() -> createGuard(compliantProps, devEnv, emptyFactory).validate())
                .doesNotThrowAnyException();

        StaticListableBeanFactory fullFactory = createCompliantProdFactory();
        assertThatCode(() -> createGuard(compliantProps, prodEnv, fullFactory).validate())
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("prod 开启态违反 6 项安全底线任一项均须在启动期 Fail-Fast 抛出 IllegalStateException")
    void shouldFailFastOnAllSixProdViolations() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");

        // 1. 缺 StringRedisTemplate 或退化内存存储
        StaticListableBeanFactory noRedisFactory = createCompliantProdFactoryExcluding("stringRedisTemplate");
        assertThatThrownBy(() -> createGuard(buildCompliantProdProperties(), prodEnv, noRedisFactory).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("StringRedisTemplate");

        StaticListableBeanFactory memTicketFactory = createCompliantProdFactory();
        memTicketFactory.addBean("socialTicketStore", new InMemorySocialTicketStore());
        assertThatThrownBy(() -> createGuard(buildCompliantProdProperties(), prodEnv, memTicketFactory).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("InMemorySocialTicketStore");

        StaticListableBeanFactory memStateFactory = createCompliantProdFactory();
        memStateFactory.addBean("socialStateStore", new InMemorySocialStateStore());
        assertThatThrownBy(() -> createGuard(buildCompliantProdProperties(), prodEnv, memStateFactory).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("InMemorySocialStateStore");

        // 2. allowed-redirect-origins 为空或含 *
        SolidExtAuthSocialProperties emptyOrigins = buildCompliantProdProperties();
        emptyOrigins.setAllowedRedirectOrigins(List.of());
        assertThatThrownBy(() -> createGuard(emptyOrigins, prodEnv, createCompliantProdFactory()).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("allowed-redirect-origins");

        SolidExtAuthSocialProperties wildcardOrigins = buildCompliantProdProperties();
        wildcardOrigins.setAllowedRedirectOrigins(List.of("https://*.example.com"));
        assertThatThrownBy(() -> createGuard(wildcardOrigins, prodEnv, createCompliantProdFactory()).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("通配符");

        // 3. 容器缺 SocialAuthTemplate
        StaticListableBeanFactory noTemplateFactory = createCompliantProdFactoryExcluding("socialAuthTemplate");
        assertThatThrownBy(() -> createGuard(buildCompliantProdProperties(), prodEnv, noTemplateFactory).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SocialAuthTemplate");

        // 4. 启用渠道缺必填项（secret / wecom.agent-id / oidc endpoints）
        SolidExtAuthSocialProperties missingSecret = buildCompliantProdProperties();
        missingSecret.getProviders().get("github").setClientSecret("");
        assertThatThrownBy(() -> createGuard(missingSecret, prodEnv, createCompliantProdFactory()).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("client-secret");

        SolidExtAuthSocialProperties missingWecomAgent = buildCompliantProdProperties();
        SolidExtAuthSocialProperties.ProviderItem wecom = new SolidExtAuthSocialProperties.ProviderItem();
        wecom.setEnabled(true);
        wecom.setProvider("WECOM");
        wecom.setClientId("wc-corp");
        wecom.setClientSecret("wc-secret");
        wecom.setWecom(new WecomAppConfig());
        missingWecomAgent.getProviders().put("wecom-main", wecom);
        assertThatThrownBy(() -> createGuard(missingWecomAgent, prodEnv, createCompliantProdFactory()).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("agent-id");

        SolidExtAuthSocialProperties missingOidcEndpoints = buildCompliantProdProperties();
        SolidExtAuthSocialProperties.ProviderItem oidcMissing = new SolidExtAuthSocialProperties.ProviderItem();
        oidcMissing.setEnabled(true);
        oidcMissing.setProvider("OIDC");
        oidcMissing.setClientId("oidc-cid");
        oidcMissing.setClientSecret("oidc-sec");
        oidcMissing.setOidc(new OidcAppConfig());
        missingOidcEndpoints.getProviders().put("oidc-main", oidcMissing);
        assertThatThrownBy(() -> createGuard(missingOidcEndpoints, prodEnv, createCompliantProdFactory()).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("issuer-uri");

        // 5. OIDC 开启 allow-insecure-http=true
        SolidExtAuthSocialProperties oidcInsecure = buildCompliantProdProperties();
        OidcAppConfig insecureCfg = new OidcAppConfig();
        insecureCfg.setIssuerUri("https://idp.example.com");
        insecureCfg.setAllowInsecureHttp(true);
        SolidExtAuthSocialProperties.ProviderItem oidcItem = new SolidExtAuthSocialProperties.ProviderItem();
        oidcItem.setEnabled(true);
        oidcItem.setProvider("OIDC");
        oidcItem.setClientId("oidc-cid");
        oidcItem.setClientSecret("oidc-sec");
        oidcItem.setOidc(insecureCfg);
        oidcInsecure.getProviders().put("oidc-main", oidcItem);
        assertThatThrownBy(() -> createGuard(oidcInsecure, prodEnv, createCompliantProdFactory()).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("allow-insecure-http");

        // 6. ignore-check-state=true / session.auto-issue=true / controller.enabled=true
        SolidExtAuthSocialProperties ignoreState = buildCompliantProdProperties();
        ignoreState.getProviders().get("github").setIgnoreCheckState(true);
        assertThatThrownBy(() -> createGuard(ignoreState, prodEnv, createCompliantProdFactory()).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ignore-check-state");

        StaticListableBeanFactory autoIssueFactory = createCompliantProdFactory();
        AtengSocialProperties badBootProps = new AtengSocialProperties();
        badBootProps.getSession().setAutoIssue(true);
        autoIssueFactory.addBean("atengSocialProperties", badBootProps);
        assertThatThrownBy(() -> createGuard(buildCompliantProdProperties(), prodEnv, autoIssueFactory).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("auto-issue");

        MockEnvironment badCtrlEnv = new MockEnvironment()
                .withProperty("ateng.boot.social.controller.enabled", "true");
        badCtrlEnv.setActiveProfiles("prod");
        assertThatThrownBy(() -> createGuard(buildCompliantProdProperties(), badCtrlEnv, createCompliantProdFactory()).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("controller.enabled");
    }

    private static ExtAuthSocialProdFailFastGuard createGuard(
            SolidExtAuthSocialProperties props,
            MockEnvironment env,
            StaticListableBeanFactory factory
    ) {
        return new ExtAuthSocialProdFailFastGuard(
                props,
                env,
                factory,
                factory.getBeanProvider(SocialAuthTemplate.class),
                factory.getBeanProvider(SocialStateStore.class),
                factory.getBeanProvider(AtengSocialProperties.class)
        );
    }

    private static SolidExtAuthSocialProperties buildCompliantProdProperties() {
        SolidExtAuthSocialProperties props = new SolidExtAuthSocialProperties();
        props.setEnabled(true);
        props.setAllowedRedirectOrigins(List.of("https://admin.example.com"));
        SolidExtAuthSocialProperties.ProviderItem github = new SolidExtAuthSocialProperties.ProviderItem();
        github.setEnabled(true);
        github.setProvider("GITHUB");
        github.setDisplayName("GitHub");
        github.setClientId("gh-cid");
        github.setClientSecret("gh-secret");
        props.getProviders().put("github", github);
        return props;
    }

    private static StaticListableBeanFactory createCompliantProdFactory() {
        return createCompliantProdFactoryExcluding("");
    }

    private static StaticListableBeanFactory createCompliantProdFactoryExcluding(String excludedBeanName) {
        StaticListableBeanFactory factory = new StaticListableBeanFactory();
        if (!"stringRedisTemplate".equals(excludedBeanName)) {
            factory.addBean("stringRedisTemplate", mock(StringRedisTemplate.class));
        }
        if (!"socialTicketStore".equals(excludedBeanName)) {
            factory.addBean("socialTicketStore", mock(SocialTicketStore.class));
        }
        if (!"socialStateStore".equals(excludedBeanName)) {
            factory.addBean("socialStateStore", mock(SocialStateStore.class));
        }
        if (!"socialAuthTemplate".equals(excludedBeanName)) {
            factory.addBean("socialAuthTemplate", mock(SocialAuthTemplate.class));
        }
        factory.addBean("atengSocialProperties", new AtengSocialProperties());
        return factory;
    }
}
