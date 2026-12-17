package io.github.atengk.solid.ext.ai.provider;

import io.github.atengk.boot.ai.properties.AiModelConfig;
import io.github.atengk.boot.ai.registry.AiModelProvider;
import io.github.atengk.solid.ext.ai.entity.ExtAiModel;
import io.github.atengk.solid.ext.ai.enums.AiModelType;
import io.github.atengk.solid.ext.ai.mapper.ExtAiModelMapper;
import io.github.atengk.solid.ext.ai.support.AiEndpointSsrfGuard;
import io.github.atengk.solid.ext.ai.support.AiModelSecretCodec;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.Map;

/**
 * 面向 {@code ateng-boot-ai} {@code AiModelRegistry} 的数据库加密模型动态提供者（键值格式：{@code m:{modelId}}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class ExtAiModelProvider implements AiModelProvider {

    /**
     * 注册表模型键值统一前缀
     */
    public static final String KEY_PREFIX = "m:";

    private final ExtAiModelMapper modelMapper;
    private final AiEndpointSsrfGuard ssrfGuard;
    private final AiModelSecretCodec secretCodec;

    /**
     * 按 {@code m:{modelId}} 解析启用 {@code CHAT} 模型配置并执行运行期 SSRF 复检。
     *
     * @param modelName 注册表模型逻辑键
     * @return {@link AiModelConfig}；非托管键、模型停用或校验未通过返回 {@code null}
     */
    @Override
    public AiModelConfig loadConfig(String modelName) {
        Long modelId = parseModelId(modelName);
        if (modelId == null) {
            return null;
        }
        ExtAiModel model = modelMapper.selectActiveByIdWithoutTenant(modelId);
        if (model == null || !Integer.valueOf(0).equals(model.getStatus())) {
            return null;
        }
        if (!AiModelType.CHAT.name().equals(model.getModelType())) {
            return null;
        }
        String normalizedBaseUrl = ssrfGuard.validateAndNormalizeBaseUrl(model.getBaseUrl());
        AiModelConfig config = new AiModelConfig();
        config.setBaseUrl(normalizedBaseUrl);
        config.setApiKey(model.getApiKeyEncrypted());
        config.setModelName(model.getModelIdentifier());
        config.setTimeout(Duration.ofSeconds(
                model.getTimeoutSeconds() != null && model.getTimeoutSeconds() > 0 ? model.getTimeoutSeconds() : 60
        ));
        Map<String, String> headers = secretCodec.decodeCustomHeaders(model.getCustomHeadersEncrypted());
        if (!headers.isEmpty()) {
            config.setCustomHeaders(headers);
        }
        return config;
    }

    /**
     * 将模型主键拼装为注册表唯一逻辑键。
     *
     * @param modelId 模型主键
     * @return {@code m:{modelId}}
     */
    public static String registryKey(Long modelId) {
        return KEY_PREFIX + modelId;
    }

    static Long parseModelId(String registryKey) {
        if (!StringUtils.hasText(registryKey)) {
            return null;
        }
        String trimmed = registryKey.trim();
        if (!trimmed.startsWith(KEY_PREFIX)) {
            return null;
        }
        try {
            long id = Long.parseLong(trimmed.substring(KEY_PREFIX.length()));
            return id > 0L ? id : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
