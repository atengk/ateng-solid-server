package io.github.atengk.solid.ext.member.api;

import io.github.atengk.solid.ext.member.api.command.AppleLoginCommand;
import io.github.atengk.solid.ext.member.api.command.CheckAppVersionCommand;
import io.github.atengk.solid.ext.member.api.command.WechatAppLoginCommand;
import io.github.atengk.solid.ext.member.api.command.WechatMpLoginCommand;
import io.github.atengk.solid.ext.member.api.dto.MemberAppVersionCheckDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberBootConfigDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberIdentityDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberSummaryDTO;
import io.github.atengk.solid.ext.member.api.enums.MemberSmsScene;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import io.github.atengk.solid.ext.member.api.result.ExtMemberResultCode;
import io.github.atengk.solid.ext.member.api.store.MemberSmsKeys;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code ateng-solid-ext-member-api} 配置默认值、参数边界、键空间、场景枚举与敏感字段脱敏单元测试。
 *
 * @author Ateng
 * @since 2026-12-24
 */
class MemberApiContractUnitTest {

    @Test
    @DisplayName("SolidExtMemberProperties 默认值与非法边界校验应当符合 Spec 11A 契约")
    void shouldValidatePropertiesDefaultsAndBounds() {
        SolidExtMemberProperties properties = new SolidExtMemberProperties();
        properties.afterPropertiesSet();

        assertThat(properties.isEnabled()).isFalse();
        assertThat(properties.isMockLoginEnabled()).isFalse();
        assertThat(properties.isAllowMockInProd()).isFalse();
        assertThat(properties.isAllowPublicTenantList()).isFalse();
        assertThat(properties.resolveTokenTimeoutSeconds()).isEqualTo(Duration.ofDays(7).toSeconds());
        assertThat(properties.resolveActiveTimeoutSeconds()).isEqualTo(-1L);
        assertThat(properties.getAvatar().getMaxSizeBytes()).isEqualTo(2_097_152L);
        assertThat(properties.getSms().getRateLimit().getPhoneHourlyLimit()).isEqualTo(5);
        assertThat(properties.getSms().getRateLimit().getPhoneDailyLimit()).isEqualTo(10);
        assertThat(properties.getSms().getRateLimit().getIpHourlyLimit()).isEqualTo(30);
        assertThat(properties.getSms().getRateLimit().getIpDailyLimit()).isEqualTo(100);
        assertThat(properties.getAccountDeleteReauthWindow()).isEqualTo(Duration.ofMinutes(15));
        assertThat(properties.getWechatOpenBaseUrl()).isEmpty();
        assertThat(properties.getApple()).isNotNull();
        assertThat(properties.getApple().isAllowInsecureHttp()).isFalse();

        SolidExtMemberProperties invalidZeroReauth = new SolidExtMemberProperties();
        invalidZeroReauth.setAccountDeleteReauthWindow(Duration.ZERO);
        assertThatThrownBy(invalidZeroReauth::afterPropertiesSet).isInstanceOf(IllegalArgumentException.class);

        SolidExtMemberProperties invalidNegativeReauth = new SolidExtMemberProperties();
        invalidNegativeReauth.setAccountDeleteReauthWindow(Duration.ofMinutes(-1));
        assertThatThrownBy(invalidNegativeReauth::afterPropertiesSet).isInstanceOf(IllegalArgumentException.class);

        SolidExtMemberProperties invalidNullApple = new SolidExtMemberProperties();
        invalidNullApple.setApple(null);
        assertThatThrownBy(invalidNullApple::afterPropertiesSet).isInstanceOf(IllegalArgumentException.class);

        SolidExtMemberProperties invalidZeroActive = new SolidExtMemberProperties();
        invalidZeroActive.setActiveTimeout(Duration.ZERO);
        assertThatThrownBy(invalidZeroActive::afterPropertiesSet).isInstanceOf(IllegalArgumentException.class);

        SolidExtMemberProperties invalidDailyRate = new SolidExtMemberProperties();
        invalidDailyRate.getSms().getRateLimit().setPhoneHourlyLimit(12);
        invalidDailyRate.getSms().getRateLimit().setPhoneDailyLimit(10);
        assertThatThrownBy(invalidDailyRate::afterPropertiesSet).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("MemberSmsKeys 与 MemberSmsScene 应当生成跨切片一致键空间并拒绝非法参数")
    void shouldBuildCanonicalSmsKeysAndParseScenes() {
        assertThat(MemberSmsScene.fromCode(null)).isEqualTo(MemberSmsScene.LOGIN);
        assertThat(MemberSmsScene.fromCode("  ")).isEqualTo(MemberSmsScene.LOGIN);
        assertThat(MemberSmsScene.fromCode("bind_phone")).isEqualTo(MemberSmsScene.BIND_PHONE);
        assertThat(MemberSmsScene.fromCode("delete_account")).isEqualTo(MemberSmsScene.DELETE_ACCOUNT);
        assertThatThrownBy(() -> MemberSmsScene.fromCode("UNKNOWN")).isInstanceOf(IllegalArgumentException.class);

        assertThat(MemberSmsKeys.codeKey(MemberSmsScene.LOGIN, 2001L, "13800138000"))
                .isEqualTo("member:sms:login:2001:13800138000");
        assertThat(MemberSmsKeys.codeKey(MemberSmsScene.DELETE_ACCOUNT, 2001L, "13800138000"))
                .isEqualTo("member:sms:delete_account:2001:13800138000");
        assertThat(MemberSmsKeys.cooldownKey(MemberSmsScene.BIND_PHONE, 0L, "13800138000"))
                .isEqualTo("member:sms:cooldown:bind_phone:0:13800138000");
        assertThat(MemberSmsKeys.phoneHourlyRateKey(2001L, "13800138000", "2026122421"))
                .isEqualTo("member:sms:rate:phone:hour:2001:13800138000:2026122421");
        assertThat(MemberSmsKeys.phoneDailyRateKey(2001L, "13800138000", "20261224"))
                .isEqualTo("member:sms:rate:phone:day:2001:13800138000:20261224");
        assertThat(MemberSmsKeys.ipHourlyRateKey(2001L, "127.0.0.1", "2026122421"))
                .isEqualTo("member:sms:rate:ip:hour:2001:127.0.0.1:2026122421");
        assertThat(MemberSmsKeys.ipDailyRateKey(2001L, "127.0.0.1", "20261224"))
                .isEqualTo("member:sms:rate:ip:day:2001:127.0.0.1:20261224");

        assertThatThrownBy(() -> MemberSmsKeys.codeKey(MemberSmsScene.LOGIN, -1L, "13800138000"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MemberSmsKeys.codeKey(MemberSmsScene.LOGIN, 0L, " "))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("ExtMemberResultCode 应当完整覆盖 127001~127034 且敏感字段须排除出 toString")
    void shouldCoverResultCodesAndExcludeSensitiveFieldsFromToString() {
        assertThat(ExtMemberResultCode.values()).hasSize(34);
        assertThat(ExtMemberResultCode.MEMBER_NOT_FOUND.getCode()).isEqualTo(127001);
        assertThat(ExtMemberResultCode.EXTENSION_NOT_GRANTED.getCode()).isEqualTo(127023);
        assertThat(ExtMemberResultCode.IDENTITY_ALREADY_BOUND.getCode()).isEqualTo(127024);
        assertThat(ExtMemberResultCode.IDENTITY_NOT_FOUND.getCode()).isEqualTo(127034);

        WechatMpLoginCommand loginCmd = WechatMpLoginCommand.builder()
                .mpAppId("wx123456")
                .jsCode("secret-js-code")
                .phoneCode("secret-phone-code")
                .build();
        assertThat(loginCmd.toString())
                .doesNotContain("secret-js-code")
                .doesNotContain("secret-phone-code");

        MemberSummaryDTO summary = MemberSummaryDTO.builder()
                .memberId(100L)
                .phone("13800138000")
                .build();
        assertThat(summary.toString()).doesNotContain("13800138000");

        WechatAppLoginCommand wxAppCmd = WechatAppLoginCommand.builder()
                .appId("wx-open-app-01")
                .code("secret-wx-app-code")
                .deviceType("APP-ANDROID")
                .build();
        assertThat(wxAppCmd.toString()).doesNotContain("secret-wx-app-code");

        AppleLoginCommand appleCmd = AppleLoginCommand.builder()
                .appId("com.example.solid")
                .identityToken("secret-apple-id-token")
                .authorizationCode("secret-apple-auth-code")
                .rawNonce("secret-raw-nonce")
                .nonce("secret-hashed-nonce")
                .nickname("Apple测试昵称")
                .build();
        assertThat(appleCmd.toString())
                .doesNotContain("secret-apple-id-token")
                .doesNotContain("secret-apple-auth-code")
                .doesNotContain("secret-raw-nonce")
                .doesNotContain("secret-hashed-nonce");

        MemberBootConfigDTO bootCfg = MemberBootConfigDTO.builder()
                .wechatMpEnabled(false)
                .wechatAppEnabled(true)
                .appleLoginEnabled(true)
                .build();
        assertThat(bootCfg.isWechatMpEnabled()).isFalse();
        assertThat(bootCfg.isWechatAppEnabled()).isTrue();
        assertThat(bootCfg.isAppleLoginEnabled()).isTrue();

        CheckAppVersionCommand verCmd = CheckAppVersionCommand.builder()
                .clientAppId("brand-app-1")
                .platform("ANDROID")
                .versionCode(100)
                .build();
        assertThat(verCmd.getPlatform()).isEqualTo("ANDROID");
        assertThat(verCmd.getVersionCode()).isEqualTo(100);
        MemberAppVersionCheckDTO verDto = MemberAppVersionCheckDTO.builder()
                .updateType(MemberAppVersionCheckDTO.UPDATE_TYPE_FORCE)
                .latestVersionName("2.0.0")
                .latestVersionCode(200)
                .minSupportedCode(150)
                .build();
        assertThat(verDto.getUpdateType()).isEqualTo("FORCE");
        assertThat(MemberAppVersionCheckDTO.UPDATE_TYPE_OPTIONAL).isEqualTo("OPTIONAL");
        assertThat(MemberAppVersionCheckDTO.UPDATE_TYPE_UP_TO_DATE).isEqualTo("UP_TO_DATE");
        assertThat(MemberIdentityDTO.class.getDeclaredFields())
                .extracting(java.lang.reflect.Field::getName)
                .doesNotContain("revokeToken", "sessionKey");
    }
}
