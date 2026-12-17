package io.github.atengk.solid.ext.ai.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.properties.SolidExtAiProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.net.InetAddress;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link AiEndpointSsrfGuard} 与 {@link AiModelSecretCodec} 单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class AiEndpointSsrfGuardAndCodecTest {

    @Test
    @DisplayName("SSRF 双检守卫应拦截私网/回环/云元数据/凭据与未授权 http，仅放行公网或白名单内网")
    void shouldEnforceSsrfGuardRules() {
        SolidExtAiProperties props = new SolidExtAiProperties();
        props.setAllowedInternalHosts(List.of("10.20.0.0/16", "ollama.corp.local"));
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");

        AiEndpointSsrfGuard guard = new AiEndpointSsrfGuard(props, prodEnv, host -> switch (host) {
            case "api.openai.com" -> new InetAddress[]{InetAddress.getByAddress(host, new byte[]{104, 18, 7, (byte) 192})};
            case "rebind.attacker.example" -> new InetAddress[]{InetAddress.getByAddress(host, new byte[]{127, 0, 0, 1})};
            case "ollama.corp.local" -> new InetAddress[]{InetAddress.getByAddress(host, new byte[]{10, 20, 1, 8})};
            case "169.254.169.254" -> new InetAddress[]{InetAddress.getByAddress(host, new byte[]{(byte) 169, (byte) 254, (byte) 169, (byte) 254})};
            default -> new InetAddress[]{InetAddress.getByName(host)};
        });

        // 1. 合法公网 https 与白名单内网推理网关均放行并裁剪末尾斜杠
        assertThat(guard.validateAndNormalizeBaseUrl("https://api.openai.com/v1/"))
                .isEqualTo("https://api.openai.com/v1");
        assertThat(guard.validateAndNormalizeBaseUrl("http://ollama.corp.local:11434/v1/"))
                .isEqualTo("http://ollama.corp.local:11434/v1");
        assertThat(guard.validateAndNormalizeBaseUrl("http://10.20.3.15:8000/v1"))
                .isEqualTo("http://10.20.3.15:8000/v1");

        // 2. 拦截未白名单内网、回环、云元数据、userinfo@ 及 prod 外网 http
        assertThatThrownBy(() -> guard.validateAndNormalizeBaseUrl("http://127.0.0.1:8000/v1"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAiResultCode.AI_MODEL_SSRF_BLOCKED.getCode());
        assertThatThrownBy(() -> guard.validateAndNormalizeBaseUrl("https://rebind.attacker.example/v1"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAiResultCode.AI_MODEL_SSRF_BLOCKED.getCode());
        assertThatThrownBy(() -> guard.validateAndNormalizeBaseUrl("http://169.254.169.254/latest/meta-data"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAiResultCode.AI_MODEL_SSRF_BLOCKED.getCode());
        assertThatThrownBy(() -> guard.validateAndNormalizeBaseUrl("https://user:pass@api.openai.com/v1"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAiResultCode.AI_MODEL_SSRF_BLOCKED.getCode());
        assertThatThrownBy(() -> guard.validateAndNormalizeBaseUrl("http://api.openai.com/v1"))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ExtAiResultCode.AI_MODEL_SSRF_BLOCKED.getCode());
    }

    @Test
    @DisplayName("密钥掩码、哨兵保留判定与附加请求头密钥级合并及清零正确生效")
    void shouldMaskAndMergeCustomHeadersSafely() {
        AiModelSecretCodec codec = new AiModelSecretCodec(new ObjectMapper());

        String masked = codec.maskApiKey("sk-live-secret-99887766");
        assertThat(masked).isEqualTo("sk-****7766");
        assertThat(codec.isPreserveKeySentinel(null, masked)).isTrue();
        assertThat(codec.isPreserveKeySentinel("", masked)).isTrue();
        assertThat(codec.isPreserveKeySentinel(masked, masked)).isTrue();
        assertThat(codec.isPreserveKeySentinel("****", masked)).isTrue();
        assertThat(codec.isPreserveKeySentinel("sk-new-key-4455", masked)).isFalse();

        Map<String, String> created = codec.sanitizeNewCustomHeaders(Map.of(
                "X-Tenant-Token", "secret-val-1",
                "X-Region", "cn-hangzhou"
        ));
        String encoded = codec.encodeCustomHeaders(created);
        assertThat(codec.extractHeaderKeys(encoded)).containsExactly("X-Region", "X-Tenant-Token");

        // 更新：传掩码保留 X-Tenant-Token 原值，移除 X-Region，新增 X-Trace
        String merged = codec.mergeCustomHeaders(
                encoded,
                Map.of("X-Tenant-Token", "****", "X-Trace", "v2"),
                List.of("X-Region"),
                false
        );
        Map<String, String> decoded = codec.decodeCustomHeaders(merged);
        assertThat(decoded).containsEntry("X-Tenant-Token", "secret-val-1");
        assertThat(decoded).containsEntry("X-Trace", "v2");
        assertThat(decoded).doesNotContainKey("X-Region");

        // 显式清空全部附加请求头
        assertThat(codec.mergeCustomHeaders(merged, null, null, true)).isNull();
    }
}
