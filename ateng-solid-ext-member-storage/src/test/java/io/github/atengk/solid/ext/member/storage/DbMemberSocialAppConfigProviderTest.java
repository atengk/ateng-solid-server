package io.github.atengk.solid.ext.member.storage;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.social.config.SocialAppConfig;
import io.github.atengk.boot.social.model.SocialProviderType;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import io.github.atengk.solid.ext.member.storage.autoconfigure.ExtMemberStorageAutoConfiguration;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberClient;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberClientMapper;
import io.github.atengk.solid.ext.member.storage.provider.DbMemberSocialAppConfigProvider;
import io.github.atengk.solid.ext.member.storage.support.MemberCryptoSupport;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.Ordered;

import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link DbMemberSocialAppConfigProvider} 命名空间隔离、渠道配置映射与微信开放平台精准前缀 URL 重写器单元测试。
 *
 * @author Ateng
 * @since 2026-12-28
 */
class DbMemberSocialAppConfigProviderTest {

    @BeforeAll
    static void initTableInfo() {
        if (TableInfoHelper.getTableInfo(ExtMemberClient.class) == null) {
            MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
            TableInfoHelper.initTableInfo(assistant, ExtMemberClient.class);
        }
    }

    @Test
    @DisplayName("未命中命名空间前缀应返回 null 且顺位低于 B 端供给器")
    void shouldReturnNullForUnmatchedPrefixAndRespectOrder() {
        ExtMemberClientMapper mapper = mock(ExtMemberClientMapper.class);
        DbMemberSocialAppConfigProvider provider = new DbMemberSocialAppConfigProvider(mapper, new SolidExtMemberProperties());

        assertThat(provider.getOrder()).isEqualTo(Ordered.LOWEST_PRECEDENCE - 100);
        assertThat(provider.getAppConfig("github")).isNull();
        assertThat(provider.getAppConfig("extmember_t0_wx123")).isNull();
        assertThat(provider.getAppConfig("extmember_social_t0_WECHAT_MP_wx123")).isNull();
        assertThat(provider.getAppConfig("extmember_social_t0_MOBILE_APP_app1")).isNull();
    }

    @Test
    @DisplayName("WECHAT_APP 逻辑键（含下划线 appId）应映射为 WECHAT_OPEN 且锁定 app 登录域")
    void shouldMapWechatAppClientWithUnderscoreAppId() {
        ExtMemberClientMapper mapper = mock(ExtMemberClientMapper.class);
        ExtMemberClient wxApp = new ExtMemberClient();
        wxApp.setTenantId(2001L);
        wxApp.setChannelType(MemberCryptoSupport.CHANNEL_WECHAT_APP);
        wxApp.setAppId("wx_open_2001");
        wxApp.setSecretConfigJson("{\"appSecret\":\"wx-app-secret-001\"}");
        wxApp.setStatus(0);
        when(mapper.selectOne(any())).thenReturn(wxApp);

        DbMemberSocialAppConfigProvider provider = new DbMemberSocialAppConfigProvider(mapper, new SolidExtMemberProperties());
        String key = MemberCryptoSupport.buildSocialLogicalAppKey(2001L, MemberCryptoSupport.CHANNEL_WECHAT_APP, "wx_open_2001");
        assertThat(key).isEqualTo("extmember_social_t2001_WECHAT_APP_wx_open_2001");

        SocialAppConfig cfg = provider.getAppConfig(key);
        assertThat(cfg).isNotNull();
        assertThat(cfg.getProvider()).isEqualTo(SocialProviderType.WECHAT_OPEN.getCode());
        assertThat(cfg.getClientId()).isEqualTo("wx_open_2001");
        assertThat(cfg.getClientSecret()).isEqualTo("wx-app-secret-001");
        assertThat(cfg.getLoginType()).isEqualTo(SolidConstants.APP_LOGIN_TYPE);
        assertThat(cfg.getAutoSignUp()).isFalse();
    }

    @Test
    @DisplayName("APPLE 逻辑键应正确装填三件套与非生产端点覆写，未查得或停用记录返回 null")
    void shouldMapAppleClientWithCredentialsAndOverrides() {
        ExtMemberClientMapper mapper = mock(ExtMemberClientMapper.class);
        ExtMemberClient apple = new ExtMemberClient();
        apple.setTenantId(0L);
        apple.setChannelType(MemberCryptoSupport.CHANNEL_APPLE);
        apple.setAppId("com.ateng.solid.app");
        apple.setPublicConfigJson("{\"appleTeamId\":\"TEAM123456\",\"appleKeyId\":\"KEY1234567\"}");
        apple.setSecretConfigJson("{\"applePrivateKeyPem\":\"-----BEGIN PRIVATE KEY-----\\nMOCK\\n-----END PRIVATE KEY-----\"}");
        apple.setStatus(0);
        when(mapper.selectOne(any())).thenReturn(apple);

        SolidExtMemberProperties props = new SolidExtMemberProperties();
        props.getApple().setIssuerUri("http://127.0.0.1:18081");
        props.getApple().setJwksUri("http://127.0.0.1:18081/auth/keys");
        props.getApple().setTokenUri("http://127.0.0.1:18081/auth/token");
        props.getApple().setRevocationUri("http://127.0.0.1:18081/auth/revoke");
        props.getApple().setAllowInsecureHttp(true);

        DbMemberSocialAppConfigProvider provider = new DbMemberSocialAppConfigProvider(mapper, props);
        String key = MemberCryptoSupport.buildSocialLogicalAppKey(0L, MemberCryptoSupport.CHANNEL_APPLE, "com.ateng.solid.app");
        SocialAppConfig cfg = provider.getAppConfig(key);

        assertThat(cfg).isNotNull();
        assertThat(cfg.getProvider()).isEqualTo(SocialProviderType.APPLE.getCode());
        assertThat(cfg.getClientId()).isEqualTo("com.ateng.solid.app");
        assertThat(cfg.getApple().getTeamId()).isEqualTo("TEAM123456");
        assertThat(cfg.getApple().getKeyId()).isEqualTo("KEY1234567");
        assertThat(cfg.getApple().getPrivateKeyPem()).contains("BEGIN PRIVATE KEY");
        assertThat(cfg.getApple().getIssuerUri()).isEqualTo("http://127.0.0.1:18081");
        assertThat(cfg.getApple().getJwksUri()).isEqualTo("http://127.0.0.1:18081/auth/keys");
        assertThat(cfg.getApple().getTokenUri()).isEqualTo("http://127.0.0.1:18081/auth/token");
        assertThat(cfg.getApple().getRevocationUri()).isEqualTo("http://127.0.0.1:18081/auth/revoke");
        assertThat(cfg.getApple().getAllowInsecureHttp()).isTrue();

        when(mapper.selectOne(any())).thenReturn(null);
        assertThat(provider.getAppConfig(key)).isNull();
    }

    @Test
    @DisplayName("微信开放平台 URL 重写器应仅改写 /sns/oauth2/ 与 /sns/userinfo 前缀，其余原样透传")
    void shouldRewriteOnlyWechatOpenOauthAndUserInfoPrefixes() {
        Function<String, String> rewriter =
                ExtMemberStorageAutoConfiguration.buildWechatOpenUrlRewriter("http://127.0.0.1:19090/");

        assertThat(rewriter.apply("https://api.weixin.qq.com/sns/oauth2/access_token?appid=wx1&code=c1"))
                .isEqualTo("http://127.0.0.1:19090/sns/oauth2/access_token?appid=wx1&code=c1");
        assertThat(rewriter.apply("https://api.weixin.qq.com/sns/userinfo?access_token=t1&openid=o1"))
                .isEqualTo("http://127.0.0.1:19090/sns/userinfo?access_token=t1&openid=o1");
        assertThat(rewriter.apply("https://api.weixin.qq.com/cgi-bin/stable_token"))
                .isEqualTo("https://api.weixin.qq.com/cgi-bin/stable_token");
        assertThat(rewriter.apply("https://api.github.com/user"))
                .isEqualTo("https://api.github.com/user");
    }
}
