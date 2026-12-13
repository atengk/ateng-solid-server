package io.github.atengk.solid.ext.message.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.core.util.ValidatorUtil;
import io.github.atengk.solid.common.spi.message.MessageChannelType;
import io.github.atengk.solid.ext.message.entity.ExtMessageChannel;
import io.github.atengk.solid.ext.message.enums.ExtMessageResultCode;
import io.github.atengk.solid.ext.message.model.MessageChannelPublicConfig;
import io.github.atengk.solid.ext.message.model.MessageChannelSecretConfig;
import io.github.atengk.solid.ext.message.vo.MessageChannelDetailVO;
import io.github.atengk.solid.ext.message.vo.MessageChannelOptionVO;
import io.github.atengk.solid.ext.message.vo.MessageChannelPageItemVO;
import io.github.atengk.solid.ext.message.vo.MessageChannelSecretStatusVO;
import org.springframework.util.StringUtils;

import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 消息渠道双列 JSON 编解码、通道配置校验、编辑态凭据合并与零明文 VO 转换器。
 *
 * @author Ateng
 * @since 2026-12-13
 */
public class MessageChannelCodec {

    /**
     * 租户内渠道唯一编码正则
     */
    public static final Pattern CHANNEL_CODE_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9_-]{0,63}$");

    /**
     * 允许配置的非 Mock 短信厂商编码集合（明确阻断 {@code MOCK} 驱动配置）
     */
    private static final Set<String> ALLOWED_SMS_SUPPLIERS = Set.of(
            "aliyun", "tencent", "huawei", "yunpian", "ctyun",
            "baidu", "jdcloud", "qiniu", "netease", "cloopen",
            "chuanglan", "mas", "unisms", "zhutong", "custom"
    );

    /**
     * 允许的 SMTP 认证模式集合
     */
    private static final Set<String> ALLOWED_EMAIL_AUTH_MODES = Set.of("AUTO", "PASSWORD", "XOAUTH2", "NONE");

    private final MessageWebhookSecurityGuard webhookSecurityGuard;

    /**
     * 构造渠道编解码与配置校验器。
     *
     * @param webhookSecurityGuard 群机器人 Webhook 出站安全守卫
     */
    public MessageChannelCodec(MessageWebhookSecurityGuard webhookSecurityGuard) {
        this.webhookSecurityGuard = Objects.requireNonNull(webhookSecurityGuard, "webhookSecurityGuard must not be null");
    }

    /**
     * 校验并归一化渠道编码。
     *
     * @param rawCode 原始渠道编码
     * @return 规范渠道编码
     */
    public String validateAndNormalizeChannelCode(String rawCode) {
        String code = MessageContextSupport.trimToNull(rawCode);
        if (code == null || !CHANNEL_CODE_PATTERN.matcher(code).matches()) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID,
                    "渠道编码仅允许小写字母、数字、下划线或短横线，且长度在 1 ~ 64 之间"
            );
        }
        return code;
    }

    /**
     * 按通道类型严格校验并归一化公开配置与敏感凭据配置（含群机器人 Webhook SSRF 与域名白名单检验）。
     *
     * @param channelType          通道类型
     * @param explicitProviderCode 外层显式厂商编码（可空）
     * @param publicConfig         公开配置对象
     * @param secretConfig         敏感凭据对象
     * @return 归一化后的双列强类型配置封装
     */
    public ValidatedChannelConfig normalizeAndValidate(
            MessageChannelType channelType,
            String explicitProviderCode,
            MessageChannelPublicConfig publicConfig,
            MessageChannelSecretConfig secretConfig
    ) {
        if (channelType == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID, "通道类型不能为空");
        }
        MessageChannelPublicConfig safePublic = publicConfig != null ? publicConfig : new MessageChannelPublicConfig();
        MessageChannelSecretConfig safeSecret = secretConfig != null ? secretConfig : new MessageChannelSecretConfig();

        return switch (channelType) {
            case WECOM, DINGTALK, FEISHU -> normalizeRobotConfig(channelType, safePublic, safeSecret);
            case SMS -> normalizeSmsConfig(explicitProviderCode, safePublic, safeSecret);
            case EMAIL -> normalizeEmailConfig(safePublic, safeSecret);
        };
    }

    /**
     * 编辑态增量合并敏感凭据：仅非空白新值覆写，传入 {@code null}/空白则保留既有库内明文，勾选显式清除标记则置空。
     *
     * @param existing             数据库既有解密凭据
     * @param incoming             本次提交的新凭据（可空）
     * @param clearWebhookSecret   是否清除群机器人加签密钥
     * @param clearAccessKeySecret 是否清除短信 AccessKeySecret
     * @param clearPassword        是否清除 SMTP 密码
     * @param clearAccessToken     是否清除 SMTP XOAUTH2 令牌
     * @return 合并后的敏感凭据模型
     */
    public MessageChannelSecretConfig mergeSecrets(
            MessageChannelSecretConfig existing,
            MessageChannelSecretConfig incoming,
            boolean clearWebhookSecret,
            boolean clearAccessKeySecret,
            boolean clearPassword,
            boolean clearAccessToken
    ) {
        MessageChannelSecretConfig base = existing != null ? existing : new MessageChannelSecretConfig();
        MessageChannelSecretConfig patch = incoming != null ? incoming : new MessageChannelSecretConfig();

        return MessageChannelSecretConfig.builder()
                .webhookUrl(pickSecretField(base.getWebhookUrl(), patch.getWebhookUrl(), false))
                .webhookSecret(pickSecretField(base.getWebhookSecret(), patch.getWebhookSecret(), clearWebhookSecret))
                .accessKeySecret(pickSecretField(base.getAccessKeySecret(), patch.getAccessKeySecret(), clearAccessKeySecret))
                .password(pickSecretField(base.getPassword(), patch.getPassword(), clearPassword))
                .accessToken(pickSecretField(base.getAccessToken(), patch.getAccessToken(), clearAccessToken))
                .build();
    }

    /**
     * 将公开配置序列化为 JSON 字符串。
     *
     * @param config 公开配置对象
     * @return JSON 字符串
     */
    public String serializePublicConfig(MessageChannelPublicConfig config) {
        return JsonUtil.toJsonString(config != null ? config : new MessageChannelPublicConfig());
    }

    /**
     * 将敏感凭据序列化为 JSON 字符串（交由 {@code StrictEncryptTypeHandler} 自动加密落库）。
     *
     * @param config 敏感凭据对象
     * @return JSON 字符串
     */
    public String serializeSecretConfig(MessageChannelSecretConfig config) {
        return JsonUtil.toJsonString(config != null ? config : new MessageChannelSecretConfig());
    }

    /**
     * 反序列化公开配置 JSON；空值安全返回空对象。
     *
     * @param json 数据库公开配置 JSON
     * @return 公开配置模型
     */
    public MessageChannelPublicConfig deserializePublicConfig(String json) {
        MessageChannelPublicConfig parsed = JsonUtil.parseObject(json, MessageChannelPublicConfig.class);
        return parsed != null ? parsed : new MessageChannelPublicConfig();
    }

    /**
     * 反序列化已解密敏感凭据 JSON；空值安全返回空对象。
     *
     * @param json 已解密敏感凭据 JSON
     * @return 敏感凭据模型
     */
    public MessageChannelSecretConfig deserializeSecretConfig(String json) {
        MessageChannelSecretConfig parsed = JsonUtil.parseObject(json, MessageChannelSecretConfig.class);
        return parsed != null ? parsed : new MessageChannelSecretConfig();
    }

    /**
     * 构建绝对不含真实凭据与完整 Webhook Token 的只读状态摘要 VO。
     *
     * @param secretConfig 已解密敏感凭据
     * @return 凭据脱敏状态视图
     */
    public MessageChannelSecretStatusVO toSecretStatusVO(MessageChannelSecretConfig secretConfig) {
        if (secretConfig == null) {
            return new MessageChannelSecretStatusVO();
        }
        return MessageChannelSecretStatusVO.builder()
                .webhookUrlConfigured(StringUtils.hasText(secretConfig.getWebhookUrl()))
                .webhookUrlMasked(MessageContextSupport.maskWebhookUrl(secretConfig.getWebhookUrl()))
                .webhookSecretConfigured(StringUtils.hasText(secretConfig.getWebhookSecret()))
                .accessKeySecretConfigured(StringUtils.hasText(secretConfig.getAccessKeySecret()))
                .passwordConfigured(StringUtils.hasText(secretConfig.getPassword()))
                .accessTokenConfigured(StringUtils.hasText(secretConfig.getAccessToken()))
                .build();
    }

    /**
     * 转换持久层渠道实体为列表项视图对象（零明文凭据）。
     *
     * @param entity 渠道实体
     * @return 列表项 VO
     */
    public MessageChannelPageItemVO toPageItemVO(ExtMessageChannel entity) {
        MessageChannelPageItemVO vo = new MessageChannelPageItemVO();
        vo.setId(entity.getId());
        vo.setTenantId(entity.getTenantId());
        vo.setChannelName(entity.getChannelName());
        vo.setChannelCode(entity.getChannelCode());
        vo.setChannelType(entity.getChannelType());
        vo.setProviderCode(entity.getProviderCode());
        vo.setPublicConfig(deserializePublicConfig(entity.getPublicConfigJson()));
        vo.setSecretStatus(toSecretStatusVO(deserializeSecretConfig(entity.getSecretConfigJson())));
        vo.setIsDefault(entity.getIsDefault());
        vo.setPlatformShared(entity.getPlatformShared());
        vo.setStatus(entity.getStatus());
        vo.setRemark(entity.getRemark());
        vo.setVersion(entity.getVersion());
        vo.setUpdateTime(entity.getUpdateTime());
        return vo;
    }

    /**
     * 转换持久层渠道实体为详情视图对象（零明文凭据）。
     *
     * @param entity 渠道实体
     * @return 详情 VO
     */
    public MessageChannelDetailVO toDetailVO(ExtMessageChannel entity) {
        MessageChannelDetailVO vo = new MessageChannelDetailVO();
        vo.setId(entity.getId());
        vo.setTenantId(entity.getTenantId());
        vo.setChannelName(entity.getChannelName());
        vo.setChannelCode(entity.getChannelCode());
        vo.setChannelType(entity.getChannelType());
        vo.setProviderCode(entity.getProviderCode());
        vo.setPublicConfig(deserializePublicConfig(entity.getPublicConfigJson()));
        vo.setSecretStatus(toSecretStatusVO(deserializeSecretConfig(entity.getSecretConfigJson())));
        vo.setIsDefault(entity.getIsDefault());
        vo.setPlatformShared(entity.getPlatformShared());
        vo.setStatus(entity.getStatus());
        vo.setRemark(entity.getRemark());
        vo.setVersion(entity.getVersion());
        vo.setCreateBy(entity.getCreateBy());
        vo.setCreateTime(entity.getCreateTime());
        vo.setUpdateBy(entity.getUpdateBy());
        vo.setUpdateTime(entity.getUpdateTime());
        return vo;
    }

    /**
     * 转换持久层渠道实体为轻量下拉选项视图对象。
     *
     * @param entity 渠道实体
     * @return 下拉选项 VO
     */
    public MessageChannelOptionVO toOptionVO(ExtMessageChannel entity) {
        return MessageChannelOptionVO.builder()
                .id(entity.getId())
                .channelName(entity.getChannelName())
                .channelCode(entity.getChannelCode())
                .channelType(entity.getChannelType())
                .isDefault(entity.getIsDefault())
                .build();
    }

    private ValidatedChannelConfig normalizeRobotConfig(
            MessageChannelType channelType,
            MessageChannelPublicConfig srcPublic,
            MessageChannelSecretConfig srcSecret
    ) {
        validateOptionalPositive(srcPublic.getPermitsPerMinute(), "permitsPerMinute");
        validateOptionalPositive(srcPublic.getBurstPermitsPerSecond(), "burstPermitsPerSecond");
        validateOptionalPositive(srcPublic.getConnectTimeoutMs(), "connectTimeoutMs");
        validateOptionalPositive(srcPublic.getReadTimeoutMs(), "readTimeoutMs");

        String rawWebhook = MessageContextSupport.trimToNull(srcSecret.getWebhookUrl());
        if (rawWebhook == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID, "群机器人 Webhook 地址不能为空");
        }
        String validatedWebhook = webhookSecurityGuard.validateWebhookUrl(rawWebhook);

        MessageChannelPublicConfig normalizedPublic = MessageChannelPublicConfig.builder()
                .permitsPerMinute(srcPublic.getPermitsPerMinute())
                .burstPermitsPerSecond(srcPublic.getBurstPermitsPerSecond())
                .connectTimeoutMs(srcPublic.getConnectTimeoutMs())
                .readTimeoutMs(srcPublic.getReadTimeoutMs())
                .build();

        String normalizedSecret = channelType == MessageChannelType.WECOM
                ? null
                : MessageContextSupport.trimToNull(srcSecret.getWebhookSecret());
        MessageChannelSecretConfig normalizedSecrets = MessageChannelSecretConfig.builder()
                .webhookUrl(validatedWebhook)
                .webhookSecret(normalizedSecret)
                .build();

        String providerCode = channelType.name().toLowerCase(Locale.ROOT);
        return new ValidatedChannelConfig(providerCode, normalizedPublic, normalizedSecrets);
    }

    private ValidatedChannelConfig normalizeSmsConfig(
            String explicitProviderCode,
            MessageChannelPublicConfig srcPublic,
            MessageChannelSecretConfig srcSecret
    ) {
        String rawSupplier = MessageContextSupport.trimToNull(srcPublic.getSupplier());
        if (rawSupplier == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID, "短信渠道厂商 supplier 不能为空");
        }
        String supplier = rawSupplier.toLowerCase(Locale.ROOT);
        if ("mock".equals(supplier)) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID, "消息中心严禁配置 Mock 虚拟短信渠道");
        }
        if (!ALLOWED_SMS_SUPPLIERS.contains(supplier)) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID,
                    "不支持的短信云厂商类型: " + rawSupplier
            );
        }

        String rawProviderCode = MessageContextSupport.trimToNull(
                srcPublic.getProviderCode() != null ? srcPublic.getProviderCode() : explicitProviderCode
        );
        if ("mock".equalsIgnoreCase(rawProviderCode)) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID, "短信驱动编码禁止设置为 mock");
        }
        String resolvedProviderCode = rawProviderCode != null ? rawProviderCode.toLowerCase(Locale.ROOT) : supplier;

        String accessKeySecret = MessageContextSupport.trimToNull(srcSecret.getAccessKeySecret());
        if (!"custom".equals(supplier) && accessKeySecret == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID, "短信渠道 AccessKeySecret 不能为空");
        }

        long dailyQuota = srcPublic.getDailyQuota() != null ? srcPublic.getDailyQuota() : 0L;
        if (dailyQuota < 0L) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID, "短信每日配额不能为负数");
        }

        MessageChannelPublicConfig normalizedPublic = MessageChannelPublicConfig.builder()
                .supplier(supplier.toUpperCase(Locale.ROOT))
                .providerCode(resolvedProviderCode)
                .accessKeyId(MessageContextSupport.trimToNull(srcPublic.getAccessKeyId()))
                .signName(MessageContextSupport.trimToNull(srcPublic.getSignName()))
                .signId(MessageContextSupport.trimToNull(srcPublic.getSignId()))
                .extCode(MessageContextSupport.trimToNull(srcPublic.getExtCode()))
                .appId(MessageContextSupport.trimToNull(srcPublic.getAppId()))
                .region(MessageContextSupport.trimToNull(srcPublic.getRegion()))
                .endpoint(MessageContextSupport.trimToNull(srcPublic.getEndpoint()))
                .defaultTemplateId(MessageContextSupport.trimToNull(srcPublic.getDefaultTemplateId()))
                .statusCallback(MessageContextSupport.trimToNull(srcPublic.getStatusCallback()))
                .dailyQuota(dailyQuota)
                .build();

        MessageChannelSecretConfig normalizedSecrets = MessageChannelSecretConfig.builder()
                .accessKeySecret(accessKeySecret)
                .build();

        return new ValidatedChannelConfig(resolvedProviderCode, normalizedPublic, normalizedSecrets);
    }

    private ValidatedChannelConfig normalizeEmailConfig(
            MessageChannelPublicConfig srcPublic,
            MessageChannelSecretConfig srcSecret
    ) {
        String host = MessageContextSupport.trimToNull(srcPublic.getHost());
        if (host == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID, "SMTP 主机 host 不能为空");
        }
        Integer port = srcPublic.getPort();
        if (port == null || port < 1 || port > 65535) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID, "SMTP 端口须在 1 ~ 65535 之间");
        }

        String rawAuthMode = MessageContextSupport.trimToNull(srcPublic.getAuthMode());
        String authMode = rawAuthMode != null ? rawAuthMode.toUpperCase(Locale.ROOT) : "AUTO";
        if (!ALLOWED_EMAIL_AUTH_MODES.contains(authMode)) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID,
                    "不支持的 SMTP 认证模式: " + rawAuthMode
            );
        }

        String protocol = MessageContextSupport.trimToNull(srcPublic.getProtocol());
        String normalizedProtocol = protocol != null ? protocol.toLowerCase(Locale.ROOT) : "smtp";
        boolean ssl = srcPublic.getSsl() == null || srcPublic.getSsl();
        boolean starttls = Boolean.TRUE.equals(srcPublic.getStarttls());

        String defaultFrom = MessageContextSupport.trimToNull(srcPublic.getDefaultFrom());
        if (defaultFrom != null && !ValidatorUtil.isEmail(defaultFrom)) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID, "默认发件人邮箱格式不合法");
        }

        String password = MessageContextSupport.trimToNull(srcSecret.getPassword());
        String accessToken = MessageContextSupport.trimToNull(srcSecret.getAccessToken());
        if ("PASSWORD".equals(authMode) && password == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID, "PASSWORD 认证模式下 SMTP 密码不能为空");
        }
        if ("XOAUTH2".equals(authMode) && accessToken == null) {
            throw new BusinessException(ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID, "XOAUTH2 认证模式下访问令牌不能为空");
        }

        MessageChannelPublicConfig normalizedPublic = MessageChannelPublicConfig.builder()
                .host(host)
                .port(port)
                .username(MessageContextSupport.trimToNull(srcPublic.getUsername()))
                .authMode(authMode)
                .protocol(normalizedProtocol)
                .ssl(ssl)
                .starttls(starttls)
                .sslTrust(MessageContextSupport.trimToNull(srcPublic.getSslTrust()))
                .defaultFrom(defaultFrom)
                .defaultFromName(MessageContextSupport.trimToNull(srcPublic.getDefaultFromName()))
                .archiveBcc(MessageContextSupport.trimToNull(srcPublic.getArchiveBcc()))
                .build();

        MessageChannelSecretConfig normalizedSecrets = MessageChannelSecretConfig.builder()
                .password(password)
                .accessToken(accessToken)
                .build();

        return new ValidatedChannelConfig(normalizedProtocol, normalizedPublic, normalizedSecrets);
    }

    private static void validateOptionalPositive(Integer value, String fieldName) {
        if (value != null && value <= 0) {
            throw new BusinessException(
                    ExtMessageResultCode.MESSAGE_CHANNEL_CONFIG_INVALID,
                    fieldName + " 必须为大于 0 的整数"
            );
        }
    }

    private static String pickSecretField(String existing, String incoming, boolean clearFlag) {
        if (clearFlag) {
            return null;
        }
        String trimmedIncoming = MessageContextSupport.trimToNull(incoming);
        if (trimmedIncoming != null) {
            return trimmedIncoming;
        }
        return MessageContextSupport.trimToNull(existing);
    }

    /**
     * 校验并归一化后的双列渠道配置聚合载体。
     *
     * @param providerCode 规范化驱动/厂商编码
     * @param publicConfig 归一化公开配置
     * @param secretConfig 归一化敏感凭据
     */
    public record ValidatedChannelConfig(
            String providerCode,
            MessageChannelPublicConfig publicConfig,
            MessageChannelSecretConfig secretConfig
    ) {
    }
}
