package io.github.atengk.solid.ext.auth.mfa.api;

import io.github.atengk.solid.ext.auth.mfa.api.command.CompleteForcedMfaSetupCommand;
import io.github.atengk.solid.ext.auth.mfa.api.command.VerifyRecoveryCodeCommand;
import io.github.atengk.solid.ext.auth.mfa.api.command.VerifyTotpCommand;
import io.github.atengk.solid.ext.auth.mfa.api.dto.CompleteForcedMfaSetupResultDTO;
import io.github.atengk.solid.ext.auth.mfa.api.dto.MfaUserStatusDTO;
import io.github.atengk.solid.ext.auth.mfa.api.dto.MfaVerifyOutcomeDTO;
import io.github.atengk.solid.ext.auth.mfa.api.enums.MfaEnforcePolicy;
import io.github.atengk.solid.ext.auth.mfa.api.enums.MfaVerifyFailureCode;
import io.github.atengk.solid.ext.auth.mfa.api.env.ExtAuthMfaEnvironmentPostProcessor;
import io.github.atengk.solid.ext.auth.mfa.api.properties.SolidExtAuthMfaProperties;
import io.github.atengk.solid.ext.auth.mfa.api.result.ExtAuthMfaResultCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.support.SpringFactoriesLoader;
import org.springframework.mock.env.MockEnvironment;

import java.io.Serializable;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code ext-auth-mfa-api} 错误码分段、契约脱敏序列化、强绑定策略与单开关环境处理器单元测试。
 *
 * @author Ateng
 * @since 2026-12-11
 */
class ExtAuthMfaApiAndEnvTest {

    @Test
    @DisplayName("ExtAuthMfaResultCode 全部 14 个常量应落在 115000~115999 分段内且唯一非空")
    void shouldStayWithinDesignatedErrorCodeSegment() {
        ExtAuthMfaResultCode[] values = ExtAuthMfaResultCode.values();
        assertThat(values).hasSize(14);
        Set<Integer> seenCodes = new HashSet<>();
        for (ExtAuthMfaResultCode item : values) {
            assertThat(item.getCode()).isBetween(115_000, 115_999);
            assertThat(item.getMsg()).isNotBlank();
            assertThat(seenCodes.add(item.getCode())).isTrue();
        }
    }

    @Test
    @DisplayName("api 模型均应实现 Serializable 且严禁在 toString() 中泄露密钥、验证码或恢复码")
    void shouldImplementSerializableAndMaskSensitiveFieldsInToString() {
        assertThat(Serializable.class).isAssignableFrom(MfaUserStatusDTO.class);
        assertThat(Serializable.class).isAssignableFrom(MfaVerifyOutcomeDTO.class);
        assertThat(Serializable.class).isAssignableFrom(CompleteForcedMfaSetupResultDTO.class);
        assertThat(Serializable.class).isAssignableFrom(VerifyTotpCommand.class);
        assertThat(Serializable.class).isAssignableFrom(VerifyRecoveryCodeCommand.class);
        assertThat(Serializable.class).isAssignableFrom(CompleteForcedMfaSetupCommand.class);

        VerifyTotpCommand totpCmd = VerifyTotpCommand.builder()
                .tenantId(0L)
                .userId(1L)
                .code("654321")
                .build();
        assertThat(totpCmd.toString()).doesNotContain("654321");

        VerifyRecoveryCodeCommand recoveryCmd = VerifyRecoveryCodeCommand.builder()
                .tenantId(0L)
                .userId(1L)
                .recoveryCode("AAAAA-BBBBB")
                .build();
        assertThat(recoveryCmd.toString()).doesNotContain("AAAAA-BBBBB");

        CompleteForcedMfaSetupCommand setupCmd = CompleteForcedMfaSetupCommand.builder()
                .tenantId(0L)
                .userId(1L)
                .totpSecret("JBSWY3DPEHPK3PXP")
                .code("123456")
                .build();
        assertThat(setupCmd.toString())
                .doesNotContain("JBSWY3DPEHPK3PXP")
                .doesNotContain("123456");

        CompleteForcedMfaSetupResultDTO setupResult = CompleteForcedMfaSetupResultDTO.success(
                List.of("CCCCC-DDDDD")
        );
        assertThat(setupResult.isCompleted()).isTrue();
        assertThat(setupResult.getFailureCode()).isEqualTo(MfaVerifyFailureCode.NONE);
        assertThat(setupResult.toString()).doesNotContain("CCCCC-DDDDD");
    }

    @Test
    @DisplayName("MfaEnforcePolicy 与 SolidExtAuthMfaProperties#requireValidIssuer 应精确执行策略与签发方校验")
    void shouldEvaluateEnforcePolicyAndValidateIssuer() {
        assertThat(MfaEnforcePolicy.OPTIONAL.isEnforcedForRoles(List.of("super_admin"))).isFalse();
        assertThat(MfaEnforcePolicy.SUPER_ADMIN_ONLY.isEnforcedForRoles(List.of("super_admin"))).isTrue();
        assertThat(MfaEnforcePolicy.SUPER_ADMIN_ONLY.isEnforcedForRoles(List.of("admin"))).isFalse();
        assertThat(MfaEnforcePolicy.ALL_USERS.isEnforcedForRoles(List.of())).isTrue();

        SolidExtAuthMfaProperties validProps = new SolidExtAuthMfaProperties();
        assertThat(validProps.requireValidIssuer()).isEqualTo("Ateng Solid");

        SolidExtAuthMfaProperties colonProps = new SolidExtAuthMfaProperties();
        colonProps.setIssuer("Ateng:Solid");
        assertThatThrownBy(colonProps::requireValidIssuer)
                .isInstanceOf(IllegalStateException.class);

        SolidExtAuthMfaProperties controlProps = new SolidExtAuthMfaProperties();
        controlProps.setIssuer("Ateng\nSolid");
        assertThatThrownBy(controlProps::requireValidIssuer)
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("ExtAuthMfaEnvironmentPostProcessor 仅在 enabled=true 时以最低优先级联动开启底座并保留外部独立配置")
    void shouldLinkBootMfaOnlyWhenEnabledAndAvoidSuppressingDownstreamWhenDisabled() {
        List<String> registeredNames = SpringFactoriesLoader.loadFactoryNames(
                EnvironmentPostProcessor.class,
                getClass().getClassLoader()
        );
        assertThat(registeredNames).contains(ExtAuthMfaEnvironmentPostProcessor.class.getName());

        ExtAuthMfaEnvironmentPostProcessor processor = new ExtAuthMfaEnvironmentPostProcessor();
        SpringApplication app = new SpringApplication();

        // 1. 关闭态不插入任何属性覆盖，避免压制下游 biz-* 独立启用 ateng.boot.mfa.enabled=true
        MockEnvironment disabledEnv = new MockEnvironment()
                .withProperty("ateng.solid.ext.auth-mfa.enabled", "false")
                .withProperty("ateng.boot.mfa.enabled", "true");
        processor.postProcessEnvironment(disabledEnv, app);
        assertThat(disabledEnv.getPropertySources().contains(
                ExtAuthMfaEnvironmentPostProcessor.DEFAULTS_PROPERTY_SOURCE_NAME)).isFalse();
        assertThat(disabledEnv.getProperty("ateng.boot.mfa.enabled", Boolean.class)).isTrue();

        // 2. 开启态以 addLast 注入安全默认值，同时允许上游 YAML 覆写具体前缀
        MockEnvironment enabledEnv = new MockEnvironment()
                .withProperty("ateng.solid.ext.auth-mfa.enabled", "true");
        enabledEnv.getPropertySources().addFirst(new MapPropertySource("customYaml",
                Map.of("ateng.boot.mfa.replay.key-prefix", "custom:mfa:replay:")));
        processor.postProcessEnvironment(enabledEnv, app);
        assertThat(enabledEnv.getPropertySources().contains(
                ExtAuthMfaEnvironmentPostProcessor.DEFAULTS_PROPERTY_SOURCE_NAME)).isTrue();
        assertThat(enabledEnv.getProperty("ateng.boot.mfa.enabled", Boolean.class)).isTrue();
        assertThat(enabledEnv.getProperty("ateng.boot.mfa.replay.key-prefix")).isEqualTo("custom:mfa:replay:");
    }
}
