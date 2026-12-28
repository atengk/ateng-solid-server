package io.github.atengk.solid.ext.member.storage.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.solid.ext.member.api.result.ExtMemberResultCode;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberClient;
import io.github.atengk.solid.ext.member.storage.model.MemberClientPublicConfig;
import io.github.atengk.solid.ext.member.storage.model.MemberClientSecretConfig;
import io.github.atengk.solid.ext.member.storage.request.MemberClientCreateRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberClientUpdateRequest;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 四渠道终端应用（{@code WECHAT_MP} / {@code WECHAT_APP} / {@code APPLE} / {@code MOBILE_APP}）
 * 结构化公开/密文配置校验与序列化协作者。
 * <p>
 * 强制约束：微信渠道必填 {@code appSecret} 并拒绝 Apple 字段；Apple 三件套仅允许全空（仅验签模式）或全填
 * （编辑态已存在私钥时留空自动保留）；{@code MOBILE_APP} 逻辑外壳强制零密钥。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-28
 */
public final class MemberClientConfigSupport {

    private static final String EMPTY_JSON = "{}";

    private MemberClientConfigSupport() {
    }

    /**
     * 归一化并校验受支持的四类终端渠道类型。
     *
     * @param rawChannel 原始渠道字符串
     * @return 大写归一化渠道类型
     */
    public static String normalizeAndValidateChannel(String rawChannel) {
        if (!StringUtils.hasText(rawChannel)) {
            throw new BusinessException(ExtMemberResultCode.CLIENT_CONFIG_INVALID, "渠道类型不能为空");
        }
        String normalized = rawChannel.trim().toUpperCase(Locale.ROOT);
        if (!MemberCryptoSupport.SUPPORTED_CLIENT_CHANNELS.contains(normalized)) {
            throw new BusinessException(
                    ExtMemberResultCode.CLIENT_CONFIG_INVALID,
                    "不支持的渠道类型，仅允许 WECHAT_MP / WECHAT_APP / APPLE / MOBILE_APP"
            );
        }
        return normalized;
    }

    /**
     * 校验并构建新增终端应用的公开配置、密文配置与不可逆脱敏摘要。
     *
     * @param channelType 归一化渠道类型
     * @param request     新增请求
     * @return 校验后的序列化配置载荷
     */
    public static ResolvedClientConfig resolveForCreate(String channelType, MemberClientCreateRequest request) {
        MemberClientPublicConfig basePublic = parseAndValidatePublicConfigJson(request.getPublicConfigJson());
        String appSecret = trimToNull(request.getAppSecret());
        String appleTeamId = trimToNull(request.getAppleTeamId());
        String appleKeyId = trimToNull(request.getAppleKeyId());
        String applePrivateKeyPem = trimToNull(request.getApplePrivateKeyPem());

        if (isWechatChannel(channelType)) {
            assertNoAppleFields(appleTeamId, appleKeyId, applePrivateKeyPem);
            if (appSecret == null) {
                throw new BusinessException(ExtMemberResultCode.CLIENT_SECRET_REQUIRED);
            }
            basePublic.setAppleTeamId(null);
            basePublic.setAppleKeyId(null);
            return new ResolvedClientConfig(
                    serializePublicConfig(basePublic, request.getPublicConfigJson()),
                    JsonUtil.toJsonString(new MemberClientSecretConfig(appSecret)),
                    MemberCryptoSupport.maskSecret(appSecret)
            );
        }

        if (MemberCryptoSupport.CHANNEL_APPLE.equals(channelType)) {
            if (appSecret != null) {
                throw new BusinessException(ExtMemberResultCode.CLIENT_CONFIG_INVALID, "APPLE 渠道禁止填写 appSecret");
            }
            int filledCount = countNonNull(appleTeamId, appleKeyId, applePrivateKeyPem);
            if (filledCount != 0 && filledCount != 3) {
                throw new BusinessException(
                        ExtMemberResultCode.CLIENT_CONFIG_INVALID,
                        "APPLE 渠道的 appleTeamId、appleKeyId 与 applePrivateKeyPem 必须全空或三项全填"
                );
            }
            if (filledCount == 0) {
                basePublic.setAppleTeamId(null);
                basePublic.setAppleKeyId(null);
                return new ResolvedClientConfig(
                        serializePublicConfig(basePublic, request.getPublicConfigJson()),
                        EMPTY_JSON,
                        null
                );
            }
            basePublic.setAppleTeamId(appleTeamId);
            basePublic.setAppleKeyId(appleKeyId);
            MemberClientSecretConfig secret = MemberClientSecretConfig.builder()
                    .applePrivateKeyPem(applePrivateKeyPem)
                    .build();
            return new ResolvedClientConfig(
                    JsonUtil.toJsonString(basePublic),
                    JsonUtil.toJsonString(secret),
                    MemberCryptoSupport.maskApplePrivateKey(applePrivateKeyPem)
            );
        }

        // MOBILE_APP 零密钥逻辑外壳
        if (appSecret != null || appleTeamId != null || appleKeyId != null || applePrivateKeyPem != null) {
            throw new BusinessException(ExtMemberResultCode.CLIENT_CONFIG_INVALID, "MOBILE_APP 逻辑外壳严禁配置任何密钥字段");
        }
        basePublic.setAppleTeamId(null);
        basePublic.setAppleKeyId(null);
        return new ResolvedClientConfig(
                serializePublicConfig(basePublic, request.getPublicConfigJson()),
                EMPTY_JSON,
                null
        );
    }

    /**
     * 校验并构建编辑终端应用的公开配置、密文配置与不可逆脱敏摘要（密钥留空保留原值）。
     *
     * @param existing 既有实体
     * @param request  编辑请求
     * @return 校验后的序列化配置载荷
     */
    public static ResolvedClientConfig resolveForUpdate(ExtMemberClient existing, MemberClientUpdateRequest request) {
        String channelType = existing.getChannelType();
        MemberClientPublicConfig existingPublic = parsePublicConfig(existing.getPublicConfigJson());
        MemberClientPublicConfig targetPublic = StringUtils.hasText(request.getPublicConfigJson())
                ? parseAndValidatePublicConfigJson(request.getPublicConfigJson())
                : existingPublic;
        String appSecret = trimToNull(request.getAppSecret());
        String rawTeamId = request.getAppleTeamId();
        String rawKeyId = request.getAppleKeyId();
        String submittedPem = trimToNull(request.getApplePrivateKeyPem());

        if (isWechatChannel(channelType)) {
            assertNoAppleFields(trimToNull(rawTeamId), trimToNull(rawKeyId), submittedPem);
            String nextSecretJson = existing.getSecretConfigJson();
            String nextMasked = existing.getSecretMasked();
            if (appSecret != null) {
                nextSecretJson = JsonUtil.toJsonString(new MemberClientSecretConfig(appSecret));
                nextMasked = MemberCryptoSupport.maskSecret(appSecret);
            }
            String nextPublicJson = StringUtils.hasText(request.getPublicConfigJson())
                    ? request.getPublicConfigJson().trim()
                    : existing.getPublicConfigJson();
            return new ResolvedClientConfig(nextPublicJson, nextSecretJson, nextMasked);
        }

        if (MemberCryptoSupport.CHANNEL_APPLE.equals(channelType)) {
            if (appSecret != null) {
                throw new BusinessException(ExtMemberResultCode.CLIENT_CONFIG_INVALID, "APPLE 渠道禁止填写 appSecret");
            }
            // 三项均为 null 且未传新私钥表示本次不改动既有 Apple 凭据三件套
            if (rawTeamId == null && rawKeyId == null && submittedPem == null) {
                if (StringUtils.hasText(request.getPublicConfigJson())) {
                    targetPublic.setAppleTeamId(trimToNull(existingPublic.getAppleTeamId()));
                    targetPublic.setAppleKeyId(trimToNull(existingPublic.getAppleKeyId()));
                    return new ResolvedClientConfig(
                            JsonUtil.toJsonString(targetPublic),
                            existing.getSecretConfigJson(),
                            existing.getSecretMasked()
                    );
                }
                return new ResolvedClientConfig(
                        existing.getPublicConfigJson(),
                        existing.getSecretConfigJson(),
                        existing.getSecretMasked()
                );
            }

            String nextTeamId = trimToNull(rawTeamId);
            String nextKeyId = trimToNull(rawKeyId);
            // 显式提交全空白（如空串）且未传新私钥，降级为仅 identityToken 验签模式
            if (nextTeamId == null && nextKeyId == null && submittedPem == null) {
                targetPublic.setAppleTeamId(null);
                targetPublic.setAppleKeyId(null);
                return new ResolvedClientConfig(
                        JsonUtil.toJsonString(targetPublic),
                        EMPTY_JSON,
                        null
                );
            }

            MemberClientSecretConfig existingSecret = parseSecretConfig(existing.getSecretConfigJson());
            String existingPem = trimToNull(existingSecret.getApplePrivateKeyPem());
            String effectivePem = submittedPem != null ? submittedPem : existingPem;
            if (nextTeamId == null || nextKeyId == null || effectivePem == null) {
                throw new BusinessException(
                        ExtMemberResultCode.CLIENT_CONFIG_INVALID,
                        "APPLE 渠道的 appleTeamId、appleKeyId 与 applePrivateKeyPem 必须全空或三项全填"
                );
            }
            targetPublic.setAppleTeamId(nextTeamId);
            targetPublic.setAppleKeyId(nextKeyId);
            String nextSecretJson = submittedPem != null
                    ? JsonUtil.toJsonString(MemberClientSecretConfig.builder().applePrivateKeyPem(submittedPem).build())
                    : existing.getSecretConfigJson();
            String nextMasked = submittedPem != null
                    ? MemberCryptoSupport.maskApplePrivateKey(submittedPem)
                    : (StringUtils.hasText(existing.getSecretMasked())
                    ? existing.getSecretMasked()
                    : MemberCryptoSupport.maskApplePrivateKey(existingPem));
            return new ResolvedClientConfig(JsonUtil.toJsonString(targetPublic), nextSecretJson, nextMasked);
        }

        // MOBILE_APP 逻辑外壳编辑时仍禁止写入任何密钥
        if (appSecret != null || trimToNull(rawTeamId) != null || trimToNull(rawKeyId) != null || submittedPem != null) {
            throw new BusinessException(ExtMemberResultCode.CLIENT_CONFIG_INVALID, "MOBILE_APP 逻辑外壳严禁配置任何密钥字段");
        }
        String nextPublicJson = StringUtils.hasText(request.getPublicConfigJson())
                ? request.getPublicConfigJson().trim()
                : existing.getPublicConfigJson();
        return new ResolvedClientConfig(nextPublicJson, EMPTY_JSON, null);
    }

    /**
     * 安全解析终端应用公开配置 JSON（空或异常时回退空对象）。
     *
     * @param rawJson 原始 JSON 文本
     * @return 公开配置对象
     */
    public static MemberClientPublicConfig parsePublicConfig(String rawJson) {
        if (!StringUtils.hasText(rawJson)) {
            return new MemberClientPublicConfig();
        }
        try {
            MemberClientPublicConfig parsed = JsonUtil.parseObject(rawJson, MemberClientPublicConfig.class);
            return parsed != null ? parsed : new MemberClientPublicConfig();
        } catch (RuntimeException ex) {
            return new MemberClientPublicConfig();
        }
    }

    /**
     * 安全解析终端应用密钥配置 JSON（空或异常时回退空对象）。
     *
     * @param rawJson 原始 JSON 文本
     * @return 密钥配置对象
     */
    public static MemberClientSecretConfig parseSecretConfig(String rawJson) {
        if (!StringUtils.hasText(rawJson)) {
            return new MemberClientSecretConfig();
        }
        try {
            MemberClientSecretConfig parsed = JsonUtil.parseObject(rawJson, MemberClientSecretConfig.class);
            return parsed != null ? parsed : new MemberClientSecretConfig();
        } catch (RuntimeException ex) {
            return new MemberClientSecretConfig();
        }
    }

    @SuppressWarnings("unchecked")
    private static MemberClientPublicConfig parseAndValidatePublicConfigJson(String raw) {
        if (!StringUtils.hasText(raw)) {
            return new MemberClientPublicConfig();
        }
        String trimmed = raw.trim();
        if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
            throw new BusinessException(ExtMemberResultCode.CLIENT_CONFIG_INVALID, "publicConfigJson 必须为合法 JSON 对象");
        }
        try {
            Map<String, Object> rawMap = JsonUtil.parseObject(trimmed, Map.class);
            if (rawMap == null) {
                return new MemberClientPublicConfig();
            }
            Object extrasObj = rawMap.get("extras");
            Map<String, Object> extras = extrasObj instanceof Map<?, ?> map
                    ? new LinkedHashMap<>((Map<String, Object>) map)
                    : new LinkedHashMap<>();
            return MemberClientPublicConfig.builder()
                    .appleTeamId(rawMap.get("appleTeamId") instanceof String s ? trimToNull(s) : null)
                    .appleKeyId(rawMap.get("appleKeyId") instanceof String s ? trimToNull(s) : null)
                    .extras(extras)
                    .build();
        } catch (RuntimeException ex) {
            throw new BusinessException(ExtMemberResultCode.CLIENT_CONFIG_INVALID, "publicConfigJson 必须为合法 JSON 对象");
        }
    }

    private static String serializePublicConfig(MemberClientPublicConfig publicConfig, String originalRaw) {
        if (StringUtils.hasText(originalRaw)) {
            return originalRaw.trim();
        }
        if (!StringUtils.hasText(publicConfig.getAppleTeamId())
                && !StringUtils.hasText(publicConfig.getAppleKeyId())
                && (publicConfig.getExtras() == null || publicConfig.getExtras().isEmpty())) {
            return EMPTY_JSON;
        }
        return JsonUtil.toJsonString(publicConfig);
    }

    private static boolean isWechatChannel(String channelType) {
        return MemberCryptoSupport.CHANNEL_WECHAT_MP.equals(channelType)
                || MemberCryptoSupport.CHANNEL_WECHAT_APP.equals(channelType);
    }

    private static void assertNoAppleFields(String appleTeamId, String appleKeyId, String applePrivateKeyPem) {
        if (appleTeamId != null || appleKeyId != null || applePrivateKeyPem != null) {
            throw new BusinessException(ExtMemberResultCode.CLIENT_CONFIG_INVALID, "仅 APPLE 渠道允许填写 Apple 登录凭据字段");
        }
    }

    private static int countNonNull(String... values) {
        int count = 0;
        for (String value : values) {
            if (value != null) {
                count++;
            }
        }
        return count;
    }

    private static String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * 校验完成后的终端应用公开/密文序列化载荷。
     *
     * @param publicConfigJson 公开配置 JSON
     * @param secretConfigJson 密文配置 JSON
     * @param secretMasked     不可逆脱敏摘要（零密钥模式为 {@code null}）
     */
    public record ResolvedClientConfig(
            String publicConfigJson,
            String secretConfigJson,
            String secretMasked
    ) {
    }
}
