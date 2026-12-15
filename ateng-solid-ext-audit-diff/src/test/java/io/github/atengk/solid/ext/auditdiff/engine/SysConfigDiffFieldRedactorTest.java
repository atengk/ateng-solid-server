package io.github.atengk.solid.ext.auditdiff.engine;

import io.github.atengk.boot.auditdiff.model.DiffFieldContext;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.audit.AuditDiffBizTypes;
import io.github.atengk.solid.ext.auditdiff.properties.SolidExtAuditDiffProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.LinkedHashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link SysConfigDiffFieldRedactor} 防线 3 系统参数动态条件遮蔽规则单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class SysConfigDiffFieldRedactorTest {

    @ParameterizedTest
    @ValueSource(strings = {
            SolidConstants.INIT_PASSWORD_CONFIG_KEY,
            "sys.sms.apiSecret",
            "app.auth.privateKey",
            "sso.oauth.clientToken",
            "security.jwt.signing_key",
            "storage.s3.accessCredential",
            "mail.smtp.pwd",
            "custom.salt"
    })
    @DisplayName("精确内置高敏键及命中敏感词尾的系统参数 configValue 应当强制遮蔽")
    void shouldRedactSensitiveConfigKeys(String configKey) {
        SysConfigDiffFieldRedactor redactor = new SysConfigDiffFieldRedactor(new SolidExtAuditDiffProperties());
        DiffFieldContext ctx = DiffFieldContext.builder()
                .bizType(AuditDiffBizTypes.SYS_CONFIG)
                .fieldName("configValue")
                .build();

        Boolean decision = AuditDiffRedactorContext.runWithConfigKey(configKey, () -> redactor.shouldRedact(ctx));
        assertThat(decision).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "sys.login.maxRetryCount",
            "sys.auth.tokenExpireMinutes",
            "sys.password.minLength",
            "sys.password.expireDays",
            "sys.account.initStatus",
            "sys.index.skinName",
            "sys.user.captchaEnabled"
    })
    @DisplayName("命中非敏元数据后缀词尾的系统参数应当精准豁免，不误伤明文对照")
    void shouldExemptNonSensitiveMetadataConfigKeys(String configKey) {
        SysConfigDiffFieldRedactor redactor = new SysConfigDiffFieldRedactor(new SolidExtAuditDiffProperties());
        DiffFieldContext ctx = DiffFieldContext.builder()
                .bizType(AuditDiffBizTypes.SYS_CONFIG)
                .fieldName("configValue")
                .build();

        Boolean decision = AuditDiffRedactorContext.runWithConfigKey(configKey, () -> redactor.shouldRedact(ctx));
        assertThat(decision).isFalse();
    }

    @Test
    @DisplayName("可配置 redacted-config-keys 忽略大小写命中、缺失键 Fail-Closed 且非 configValue/非 sys_config 放行")
    void shouldSupportConfiguredKeysFailClosedWhenMissingAndIgnoreOtherFields() {
        SolidExtAuditDiffProperties props = new SolidExtAuditDiffProperties();
        props.setRedactedConfigKeys(new LinkedHashSet<>(Set.of("biz.webhook.customHeader")));
        SysConfigDiffFieldRedactor redactor = new SysConfigDiffFieldRedactor(props);

        DiffFieldContext configValueCtx = DiffFieldContext.builder()
                .bizType(AuditDiffBizTypes.SYS_CONFIG)
                .fieldName("configValue")
                .build();

        assertThat(AuditDiffRedactorContext.runWithConfigKey("BIZ.WEBHOOK.CUSTOMHEADER",
                () -> redactor.shouldRedact(configValueCtx))).isTrue();
        // 缺少 configKey 上下文时 Fail-Closed
        assertThat(redactor.shouldRedact(configValueCtx)).isTrue();

        // 非 configValue 字段或非 sys_config 业务类型不受本动态遮蔽器拦截
        DiffFieldContext configNameCtx = DiffFieldContext.builder()
                .bizType(AuditDiffBizTypes.SYS_CONFIG)
                .fieldName("configName")
                .build();
        assertThat(AuditDiffRedactorContext.runWithConfigKey(SolidConstants.INIT_PASSWORD_CONFIG_KEY,
                () -> redactor.shouldRedact(configNameCtx))).isFalse();

        DiffFieldContext otherBizCtx = DiffFieldContext.builder()
                .bizType(AuditDiffBizTypes.SYS_USER)
                .fieldName("configValue")
                .build();
        assertThat(redactor.shouldRedact(otherBizCtx)).isFalse();
    }
}
