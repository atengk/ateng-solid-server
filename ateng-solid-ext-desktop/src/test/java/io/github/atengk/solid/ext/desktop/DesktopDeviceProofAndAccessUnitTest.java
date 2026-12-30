package io.github.atengk.solid.ext.desktop;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.desktop.enums.DesktopOsType;
import io.github.atengk.solid.ext.desktop.enums.DesktopProofAction;
import io.github.atengk.solid.ext.desktop.properties.SolidExtDesktopProperties;
import io.github.atengk.solid.ext.desktop.result.ExtDesktopResultCode;
import io.github.atengk.solid.ext.desktop.support.DesktopDeviceProofSupport;
import io.github.atengk.solid.ext.desktop.support.ExtDesktopDeviceAccessSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 桌面终端防伪 HMAC-SHA256 动作前缀验签、时间窗、离线 Nonce 防重放及桌面请求头校验纯单元测试。
 *
 * @author Ateng
 * @since 2026-12-30
 */
class DesktopDeviceProofAndAccessUnitTest {

    private final DesktopDeviceProofSupport proofSupport = new DesktopDeviceProofSupport(
            new SolidExtDesktopProperties(),
            null
    );

    @AfterEach
    void tearDown() {
        proofSupport.destroy();
    }

    @Test
    @DisplayName("防伪密钥应为 32 字节高熵 Base64URL，动作前缀签名应彻底阻断跨端点重放与篡改")
    void shouldGenerateHighEntropySecretAndVerifyActionPrefixedSignature() {
        String secret1 = proofSupport.generateDeviceSecret();
        String secret2 = proofSupport.generateDeviceSecret();
        assertThat(secret1).isNotBlank().isNotEqualTo(secret2);
        assertThat(Base64.getUrlDecoder().decode(secret1)).hasSize(32);

        long nowEpoch = Instant.now().getEpochSecond();
        String nonce = "nonce-desktop-check-0001";
        String wipeCheckSig = DesktopDeviceProofSupport.computeSignature(
                secret1, DesktopProofAction.WIPE_CHECK, 10001L, "desk-win-0001", nowEpoch, nonce
        );

        assertThat(proofSupport.verifySignature(
                secret1, DesktopProofAction.WIPE_CHECK, 10001L, "desk-win-0001", nowEpoch, nonce, wipeCheckSig
        )).isTrue();
        // 跨端点动作前缀重放（拿 WIPE_CHECK 签名调 WIPE_ACK）必须验签失败
        assertThat(proofSupport.verifySignature(
                secret1, DesktopProofAction.WIPE_ACK, 10001L, "desk-win-0001", nowEpoch, nonce, wipeCheckSig
        )).isFalse();
        // 篡改 deviceRecordId / deviceId / secret 均必须验签失败
        assertThat(proofSupport.verifySignature(
                secret1, DesktopProofAction.WIPE_CHECK, 10002L, "desk-win-0001", nowEpoch, nonce, wipeCheckSig
        )).isFalse();
        assertThat(proofSupport.verifySignature(
                secret2, DesktopProofAction.WIPE_CHECK, 10001L, "desk-win-0001", nowEpoch, nonce, wipeCheckSig
        )).isFalse();
        assertThat(proofSupport.verifySignature(
                secret1, DesktopProofAction.WIPE_CHECK, 10001L, "desk-win-0001", nowEpoch, nonce, "not-base64!!!"
        )).isFalse();
    }

    @Test
    @DisplayName("时间窗偏移（±300s）与无 Redis 退化有界内存 Nonce 应严格一次性防重放")
    void shouldEnforceTimestampSkewAndOneTimeNonceReplayProtection() {
        long nowEpoch = Instant.now().getEpochSecond();
        assertThat(proofSupport.isTimestampWithinSkew(nowEpoch)).isTrue();
        assertThat(proofSupport.isTimestampWithinSkew(nowEpoch - 300L)).isTrue();
        assertThat(proofSupport.isTimestampWithinSkew(nowEpoch + 300L)).isTrue();
        assertThat(proofSupport.isTimestampWithinSkew(nowEpoch - 301L)).isFalse();
        assertThat(proofSupport.isTimestampWithinSkew(nowEpoch + 301L)).isFalse();

        String nonce = "nonce-one-time-0001";
        assertThat(proofSupport.tryConsumeNonce(10001L, nonce)).isTrue();
        assertThat(proofSupport.tryConsumeNonce(10001L, nonce)).isFalse();
        assertThat(proofSupport.tryConsumeNonce(10002L, nonce)).isTrue();
        assertThat(proofSupport.tryConsumeNonce(10001L, "short")).isFalse();
    }

    @Test
    @DisplayName("桌面心跳请求头校验与操作系统至 Tauri 发版目标平台映射应符合规范")
    void shouldValidateDesktopHeadersAndMapOsTypeToReleaseTarget() {
        ExtDesktopDeviceAccessSupport accessSupport = new ExtDesktopDeviceAccessSupport(null);
        assertThat(accessSupport.requireDesktopHeartbeatDeviceId("desktop", "  desk-mac-0001  "))
                .isEqualTo("desk-mac-0001");

        assertThatThrownBy(() -> accessSupport.requireDesktopHeartbeatDeviceId("WEB", "desk-mac-0001"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtDesktopResultCode.DESKTOP_DEVICE_REQUEST_INVALID.getCode());

        assertThatThrownBy(() -> accessSupport.requireDesktopHeartbeatDeviceId("DESKTOP", "short"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(ExtDesktopResultCode.DESKTOP_DEVICE_REQUEST_INVALID.getCode());

        assertThat(DesktopOsType.fromCode("windows")).isEqualTo(DesktopOsType.WINDOWS);
        assertThat(DesktopOsType.WINDOWS.getReleaseTarget()).isEqualTo("windows");
        assertThat(DesktopOsType.fromCode("darwin")).isEqualTo(DesktopOsType.MACOS);
        assertThat(DesktopOsType.MACOS.getReleaseTarget()).isEqualTo("darwin");
        assertThat(DesktopOsType.LINUX.getReleaseTarget()).isEqualTo("linux");
    }
}
