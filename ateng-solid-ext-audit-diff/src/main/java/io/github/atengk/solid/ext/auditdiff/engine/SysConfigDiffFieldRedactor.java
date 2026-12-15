package io.github.atengk.solid.ext.auditdiff.engine;

import io.github.atengk.boot.auditdiff.model.DiffFieldContext;
import io.github.atengk.boot.auditdiff.spi.DiffFieldRedactor;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.spi.audit.AuditDiffBizTypes;
import io.github.atengk.solid.ext.auditdiff.properties.SolidExtAuditDiffProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 系统参数（{@code sys_config.configValue}）防线 3 动态条件遮蔽处理器。
 * <p>
 * 采用 {@code Fail-Closed} 安全策略：针对 {@code sys.user.initPassword}、可配 {@code redacted-config-keys}
 * 清单以及按分隔符/驼峰切分后的敏感词尾（同时豁免明确非敏元数据词尾，如 {@code count}/{@code minutes}/{@code length} 等）
 * 强制遮蔽为 {@code ***[PROTECTED]}；当上下文缺失 {@code configKey} 时默认按高敏遮蔽处理。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class SysConfigDiffFieldRedactor implements DiffFieldRedactor {

    private static final String CONFIG_VALUE_FIELD = "configValue";
    private static final String CONFIG_KEY_FIELD = "configKey";

    private static final Set<String> NON_SENSITIVE_SUFFIX_TOKENS = Set.of(
            "count", "time", "at", "date", "expire", "expires", "expiry",
            "minutes", "minute", "hours", "hour", "days", "day",
            "ttl", "seconds", "second", "millis", "ms",
            "length", "len", "flag", "enabled", "disabled",
            "type", "mode", "version", "ver", "id",
            "algorithm", "alg", "strategy", "policy",
            "status", "state", "url", "uri", "path",
            "name", "label", "desc", "description",
            "size", "limit", "max", "min", "interval", "threshold",
            "prefix", "suffix", "format", "pattern"
    );

    private static final Set<String> SENSITIVE_TAIL_TOKENS = Set.of(
            "password", "passwd", "pwd", "secret", "token",
            "key", "private", "credential", "credentials", "salt", "passphrase"
    );

    private static final Set<String> STRONG_SENSITIVE_TOKENS = Set.of(
            "password", "passwd", "pwd", "secret",
            "private", "credential", "credentials", "salt", "passphrase"
    );

    private final SolidExtAuditDiffProperties properties;

    @Override
    public boolean shouldRedact(DiffFieldContext context) {
        if (context == null) {
            return false;
        }
        if (!AuditDiffBizTypes.SYS_CONFIG.equals(context.getBizType())
                || !CONFIG_VALUE_FIELD.equals(context.getFieldName())) {
            return false;
        }

        String configKey = resolveConfigKey(context);
        // 无法识别参数键名时遵循 Fail-Closed 强制遮蔽，避免误放行高敏配置明文
        if (!StringUtils.hasText(configKey)) {
            return true;
        }
        String normalizedKey = configKey.trim();

        // 1. 精确命中内置初始密码键或自定义可配高敏键清单
        if (SolidConstants.INIT_PASSWORD_CONFIG_KEY.equalsIgnoreCase(normalizedKey)) {
            return true;
        }
        Set<String> extraKeys = properties != null ? properties.getRedactedConfigKeys() : null;
        if (extraKeys != null) {
            for (String item : extraKeys) {
                if (StringUtils.hasText(item) && item.trim().equalsIgnoreCase(normalizedKey)) {
                    return true;
                }
            }
        }

        // 2. 分隔符 + 驼峰切分末段与强敏词判定（非敏元数据词尾豁免，避免误伤 maxRetryCount/tokenExpireMinutes）
        List<String> tokens = splitIdentifierTokens(normalizedKey);
        if (tokens.isEmpty()) {
            return true;
        }
        String lastToken = tokens.get(tokens.size() - 1);
        if (NON_SENSITIVE_SUFFIX_TOKENS.contains(lastToken)) {
            return false;
        }
        if (SENSITIVE_TAIL_TOKENS.contains(lastToken)) {
            return true;
        }
        for (String token : tokens) {
            if (STRONG_SENSITIVE_TOKENS.contains(token)) {
                return true;
            }
        }
        return false;
    }

    private static String resolveConfigKey(DiffFieldContext context) {
        String threadLocalKey = AuditDiffRedactorContext.getConfigKey();
        if (StringUtils.hasText(threadLocalKey)) {
            return threadLocalKey;
        }
        String fromNewOwner = extractConfigKeyFromOwner(context.getNewOwner());
        if (StringUtils.hasText(fromNewOwner)) {
            return fromNewOwner;
        }
        return extractConfigKeyFromOwner(context.getOldOwner());
    }

    private static String extractConfigKeyFromOwner(Object owner) {
        if (owner == null) {
            return null;
        }
        if (owner instanceof Map<?, ?> map) {
            Object raw = map.get(CONFIG_KEY_FIELD);
            return raw != null ? String.valueOf(raw) : null;
        }
        try {
            Method getter = owner.getClass().getMethod("getConfigKey");
            Object val = getter.invoke(owner);
            return val != null ? String.valueOf(val) : null;
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }

    static List<String> splitIdentifierTokens(String identifier) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int len = identifier.length();
        for (int i = 0; i < len; i++) {
            char ch = identifier.charAt(i);
            if (!Character.isLetterOrDigit(ch)) {
                flushToken(tokens, current);
                continue;
            }
            if (!current.isEmpty() && Character.isUpperCase(ch)) {
                char prev = identifier.charAt(i - 1);
                boolean prevLowerOrDigit = Character.isLowerCase(prev) || Character.isDigit(prev);
                boolean nextLower = (i + 1 < len) && Character.isLowerCase(identifier.charAt(i + 1));
                if (prevLowerOrDigit || (Character.isUpperCase(prev) && nextLower)) {
                    flushToken(tokens, current);
                }
            }
            current.append(Character.toLowerCase(ch));
        }
        flushToken(tokens, current);
        return tokens;
    }

    private static void flushToken(List<String> tokens, StringBuilder current) {
        if (!current.isEmpty()) {
            tokens.add(current.toString().toLowerCase(Locale.ROOT));
            current.setLength(0);
        }
    }
}
