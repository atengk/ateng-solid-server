package io.github.atengk.solid.ext.message.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.message.enums.ExtMessageResultCode;
import io.github.atengk.solid.ext.message.properties.SolidExtMessageProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link MessageWebhookSecurityGuard} 官方域名白名单、HTTPS 校验与 SSRF 内网阻断单元测试。
 *
 * @author Ateng
 * @since 2026-12-13
 */
class MessageWebhookSecurityGuardTest {

    @Test
    @DisplayName("应当放行解析为公网 IPv4 的内置官方群机器人域名与额外白名单域名")
    void shouldAllowOfficialAndConfiguredWhitelistHostsWithPublicIp() {
        SolidExtMessageProperties props = new SolidExtMessageProperties();
        props.setAllowedWebhookHosts(List.of("im.corp.example.com"));
        MockEnvironment env = new MockEnvironment();

        MessageWebhookSecurityGuard guard = new MessageWebhookSecurityGuard(
                props,
                env,
                host -> new InetAddress[]{InetAddress.getByAddress(host, new byte[]{1, 2, 3, 4})}
        );

        assertThat(guard.validateWebhookUrl("https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=mock-key"))
                .isEqualTo("https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=mock-key");
        assertThat(guard.validateWebhookUrl("https://im.corp.example.com/hook/mock-token"))
                .isEqualTo("https://im.corp.example.com/hook/mock-token");
    }

    @Test
    @DisplayName("应当拦截未命中白名单、非 HTTPS 与 DNS 解析为回环/云元数据/私网地址的 Webhook")
    void shouldBlockNonWhitelistedHttpAndInternalResolvedAddresses() {
        SolidExtMessageProperties props = new SolidExtMessageProperties();
        MockEnvironment env = new MockEnvironment();

        MessageWebhookSecurityGuard nonWhitelistGuard = new MessageWebhookSecurityGuard(
                props,
                env,
                host -> new InetAddress[]{InetAddress.getByAddress(host, new byte[]{1, 2, 3, 4})}
        );

        assertThatThrownBy(() -> nonWhitelistGuard.validateWebhookUrl("https://evil.example.com/hook"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMessageResultCode.MESSAGE_WEBHOOK_URL_BLOCKED.getCode());

        assertThatThrownBy(() -> nonWhitelistGuard.validateWebhookUrl("http://qyapi.weixin.qq.com/hook"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMessageResultCode.MESSAGE_WEBHOOK_URL_BLOCKED.getCode());

        // 模拟 DNS Rebinding 返回云元数据地址 169.254.169.254 或回环地址
        MessageWebhookSecurityGuard ssrfGuard = new MessageWebhookSecurityGuard(
                props,
                env,
                host -> new InetAddress[]{InetAddress.getByAddress(host, new byte[]{(byte) 169, (byte) 254, (byte) 169, (byte) 254})}
        );
        assertThatThrownBy(() -> ssrfGuard.validateWebhookUrl("https://qyapi.weixin.qq.com/cgi-bin/webhook/send"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMessageResultCode.MESSAGE_WEBHOOK_URL_BLOCKED.getCode());

        MessageWebhookSecurityGuard dnsFailGuard = new MessageWebhookSecurityGuard(
                props,
                env,
                host -> {
                    throw new UnknownHostException("mock unknown host");
                }
        );
        assertThatThrownBy(() -> dnsFailGuard.validateWebhookUrl("https://oapi.dingtalk.com/robot/send"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMessageResultCode.MESSAGE_WEBHOOK_URL_BLOCKED.getCode());
    }

    @Test
    @DisplayName("非生产开启 allowPrivateWebhookInNonProd 时允许本地 Mock；prod Profile 下强制不豁免")
    void shouldAllowPrivateInNonProdWhenExplicitlyEnabledButEnforceInProd() {
        SolidExtMessageProperties props = new SolidExtMessageProperties();
        props.setAllowPrivateWebhookInNonProd(true);

        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        MessageWebhookSecurityGuard devGuard = new MessageWebhookSecurityGuard(
                props,
                devEnv,
                host -> new InetAddress[]{InetAddress.getLoopbackAddress()}
        );
        assertThat(devGuard.validateWebhookUrl("http://127.0.0.1:18080/robot/hook"))
                .isEqualTo("http://127.0.0.1:18080/robot/hook");

        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        MessageWebhookSecurityGuard prodGuard = new MessageWebhookSecurityGuard(
                props,
                prodEnv,
                host -> new InetAddress[]{InetAddress.getLoopbackAddress()}
        );
        assertThatThrownBy(() -> prodGuard.validateWebhookUrl("http://127.0.0.1:18080/robot/hook"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtMessageResultCode.MESSAGE_WEBHOOK_URL_BLOCKED.getCode());
    }
}
