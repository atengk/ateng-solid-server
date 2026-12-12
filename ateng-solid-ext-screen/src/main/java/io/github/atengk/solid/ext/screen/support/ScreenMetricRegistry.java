package io.github.atengk.solid.ext.screen.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.spi.screen.MetricParamDefinition;
import io.github.atengk.solid.common.spi.screen.MetricParamType;
import io.github.atengk.solid.common.spi.screen.ScreenMetricDefinition;
import io.github.atengk.solid.common.spi.screen.SolidMetricDataProvider;
import io.github.atengk.solid.ext.screen.enums.ExtScreenResultCode;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 大屏白名单指标注册表与参数清洗器。
 * <p>
 * 启动期聚合全部 {@link SolidMetricDataProvider} 实现并校验 {@code metricCode} 全局唯一性，
 * 发现重复编码或非法元数据时立即 Fail-Fast 抛出 {@link IllegalStateException} 中止启动。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-12
 */
public class ScreenMetricRegistry {

    private final List<ScreenMetricDefinition> definitions;
    private final Map<String, RegisteredMetric> registryByCode;

    /**
     * 基于所有白名单指标提供者构造并校验注册表。
     *
     * @param providersProvider 指标提供者集合提供器
     */
    public ScreenMetricRegistry(ObjectProvider<List<SolidMetricDataProvider>> providersProvider) {
        this(providersProvider != null ? providersProvider.getIfAvailable(Collections::emptyList) : Collections.emptyList());
    }

    /**
     * 基于明确传入的指标提供者列表构造注册表（便于纯单元测试直接构建）。
     *
     * @param providers 指标提供者列表
     */
    public ScreenMetricRegistry(List<SolidMetricDataProvider> providers) {
        List<ScreenMetricDefinition> collected = new ArrayList<>();
        Map<String, RegisteredMetric> byCode = new LinkedHashMap<>();

        if (providers != null) {
            for (SolidMetricDataProvider provider : providers) {
                if (provider == null || CollectionUtils.isEmpty(provider.getDefinitions())) {
                    continue;
                }
                for (ScreenMetricDefinition def : provider.getDefinitions()) {
                    validateDefinition(def);
                    String code = def.metricCode().trim();
                    if (byCode.containsKey(code)) {
                        throw new IllegalStateException("存在重复的大屏白名单指标编码 metricCode: " + code);
                    }
                    ScreenMetricDefinition normalizedDef = new ScreenMetricDefinition(
                            code,
                            def.name(),
                            def.group(),
                            def.description(),
                            def.dataShape(),
                            def.supportedCardTypes(),
                            def.minIntervalSeconds(),
                            def.params()
                    );
                    collected.add(normalizedDef);
                    byCode.put(code, new RegisteredMetric(normalizedDef, provider));
                }
            }
        }
        this.definitions = List.copyOf(collected);
        this.registryByCode = Collections.unmodifiableMap(byCode);
    }

    /**
     * 返回当前全部已注册白名单指标定义列表。
     *
     * @return 不可变指标定义列表
     */
    public List<ScreenMetricDefinition> listDefinitions() {
        return definitions;
    }

    /**
     * 按指标编码查找白名单指标定义。
     *
     * @param metricCode 指标编码
     * @return 指标定义（不存在时返回空）
     */
    public Optional<ScreenMetricDefinition> findDefinition(String metricCode) {
        String normalized = ScreenContextSupport.trimToNull(metricCode);
        if (normalized == null) {
            return Optional.empty();
        }
        RegisteredMetric registered = registryByCode.get(normalized);
        return registered == null ? Optional.empty() : Optional.of(registered.definition());
    }

    /**
     * 按指标编码获取已注册条目，未命中时抛出 {@link ExtScreenResultCode#SCREEN_METRIC_NOT_ALLOWED}。
     *
     * @param metricCode 指标编码
     * @return 注册条目
     */
    public RegisteredMetric requireMetric(String metricCode) {
        String normalized = ScreenContextSupport.trimToNull(metricCode);
        if (normalized == null) {
            throw new BusinessException(ExtScreenResultCode.SCREEN_METRIC_NOT_ALLOWED, "指标编码 metricCode 不能为空");
        }
        RegisteredMetric registered = registryByCode.get(normalized);
        if (registered == null) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_METRIC_NOT_ALLOWED,
                    "未注册的白名单指标编码: " + normalized
            );
        }
        return registered;
    }

    /**
     * 严格按指标声明的参数 Schema 清洗并校验入参（仅保留已声明参数键，自动补齐默认值并拦截非法类型/枚举）。
     *
     * @param definition 指标元数据定义
     * @param rawParams  原始入参映射
     * @return 清洗后的不可变参数映射
     */
    public Map<String, Object> sanitizeAndValidateParams(
            ScreenMetricDefinition definition,
            Map<String, Object> rawParams
    ) {
        if (definition == null || CollectionUtils.isEmpty(definition.params())) {
            return Collections.emptyMap();
        }
        Map<String, Object> input = rawParams == null ? Collections.emptyMap() : rawParams;
        Map<String, Object> sanitized = new LinkedHashMap<>(definition.params().size());

        for (MetricParamDefinition paramDef : definition.params()) {
            String key = paramDef.name();
            Object rawVal = input.containsKey(key) ? input.get(key) : paramDef.defaultValue();
            if (rawVal == null || (rawVal instanceof String s && !StringUtils.hasText(s))) {
                if (paramDef.required()) {
                    throw new BusinessException(
                            ExtScreenResultCode.SCREEN_METRIC_NOT_ALLOWED,
                            "指标 " + definition.metricCode() + " 缺少必填参数: " + key
                    );
                }
                continue;
            }
            Object converted = coerceAndValidateParamValue(definition.metricCode(), paramDef, rawVal);
            sanitized.put(key, converted);
        }
        return sanitized.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(sanitized);
    }

    private static void validateDefinition(ScreenMetricDefinition def) {
        if (def == null) {
            throw new IllegalStateException("大屏指标定义不能为空");
        }
        if (!StringUtils.hasText(def.metricCode())) {
            throw new IllegalStateException("大屏指标定义缺少有效 metricCode");
        }
        if (def.dataShape() == null) {
            throw new IllegalStateException("指标 " + def.metricCode() + " 必须声明 dataShape");
        }
        if (CollectionUtils.isEmpty(def.supportedCardTypes())) {
            throw new IllegalStateException("指标 " + def.metricCode() + " 必须声明至少一种 supportedCardTypes");
        }
        Set<String> paramNames = new LinkedHashSet<>();
        for (MetricParamDefinition param : def.params()) {
            if (param == null || !StringUtils.hasText(param.name()) || param.type() == null) {
                throw new IllegalStateException("指标 " + def.metricCode() + " 存在非法参数定义");
            }
            String trimmedName = param.name().trim();
            if (!paramNames.add(trimmedName)) {
                throw new IllegalStateException("指标 " + def.metricCode() + " 存在重复参数名: " + trimmedName);
            }
        }
    }

    private static Object coerceAndValidateParamValue(
            String metricCode,
            MetricParamDefinition paramDef,
            Object rawVal
    ) {
        MetricParamType type = paramDef.type();
        return switch (type) {
            case STRING -> {
                String str = String.valueOf(rawVal).trim();
                if (str.length() > 256) {
                    throw new BusinessException(
                            ExtScreenResultCode.SCREEN_METRIC_NOT_ALLOWED,
                            "指标 " + metricCode + " 字符串参数过长: " + paramDef.name()
                    );
                }
                yield str;
            }
            case INTEGER -> parseLongParam(metricCode, paramDef.name(), rawVal);
            case DECIMAL -> parseDecimalParam(metricCode, paramDef.name(), rawVal);
            case BOOLEAN -> parseBooleanParam(metricCode, paramDef.name(), rawVal);
            case ENUM -> {
                String enumVal = String.valueOf(rawVal).trim();
                if (CollectionUtils.isEmpty(paramDef.enumValues()) || !paramDef.enumValues().contains(enumVal)) {
                    throw new BusinessException(
                            ExtScreenResultCode.SCREEN_METRIC_NOT_ALLOWED,
                            "指标 " + metricCode + " 枚举参数 " + paramDef.name() + " 不在允许范围内"
                    );
                }
                yield enumVal;
            }
        };
    }

    private static Long parseLongParam(String metricCode, String paramName, Object rawVal) {
        if (rawVal instanceof Integer i) {
            return i.longValue();
        }
        if (rawVal instanceof Long l) {
            return l;
        }
        if (rawVal instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(rawVal).trim());
        } catch (NumberFormatException ex) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_METRIC_NOT_ALLOWED,
                    "指标 " + metricCode + " 整数参数格式非法: " + paramName
            );
        }
    }

    private static BigDecimal parseDecimalParam(String metricCode, String paramName, Object rawVal) {
        if (rawVal instanceof BigDecimal bd) {
            return bd;
        }
        try {
            return new BigDecimal(String.valueOf(rawVal).trim());
        } catch (NumberFormatException ex) {
            throw new BusinessException(
                    ExtScreenResultCode.SCREEN_METRIC_NOT_ALLOWED,
                    "指标 " + metricCode + " 小数参数格式非法: " + paramName
            );
        }
    }

    private static Boolean parseBooleanParam(String metricCode, String paramName, Object rawVal) {
        if (rawVal instanceof Boolean b) {
            return b;
        }
        String normalized = String.valueOf(rawVal).trim().toLowerCase(Locale.ROOT);
        if ("true".equals(normalized)) {
            return Boolean.TRUE;
        }
        if ("false".equals(normalized)) {
            return Boolean.FALSE;
        }
        throw new BusinessException(
                ExtScreenResultCode.SCREEN_METRIC_NOT_ALLOWED,
                "指标 " + metricCode + " 布尔参数格式非法: " + paramName
        );
    }

    /**
     * 已注册指标及其关联提供者绑定条目。
     *
     * @param definition 规范化后的指标元数据定义
     * @param provider   指标数据提供者实例
     * @author Ateng
     * @since 2026-12-12
     */
    public record RegisteredMetric(ScreenMetricDefinition definition, SolidMetricDataProvider provider) {
    }
}
