package io.github.atengk.solid.ext.document.env;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@code ext-document} 与 {@code ateng-boot-document} 共享底座双开关联动及安全基线环境后置处理器。
 * <p>
 * 仅通过纯字符串键探测 {@code ateng.solid.ext.document.enabled} 与 {@code ateng.solid.ext.ai.enabled}，
 * 在共享低优先级默认属性源中幂等推导 {@code ateng.boot.document.enabled}，并无论扩展是否启用都在最高优先级安全基线中
 * 永久锁死 {@code ateng.boot.document.word.spring-el-enabled = false} 与 {@code spring-el-strict = false}，
 * 彻底阻断模板表达式注入 RCE 风险。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class ExtDocumentEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /**
     * 与后续 AI 扩展约定的共享低优先级默认属性源名称
     */
    public static final String DEFAULTS_PROPERTY_SOURCE_NAME = "atengSolidSharedDocumentDefaults";

    /**
     * 最高优先级安全基线属性源名称（确保 SpringEL 永不被配置覆写开启）
     */
    public static final String SECURITY_BASELINE_PROPERTY_SOURCE_NAME = "atengSolidDocumentSecurityBaseline";

    /**
     * 执行优先级（紧接在支付扩展之后）
     */
    public static final int ORDER = Ordered.LOWEST_PRECEDENCE - 16;

    static final String EXT_DOCUMENT_ENABLED_KEY = "ateng.solid.ext.document.enabled";
    static final String EXT_AI_ENABLED_KEY = "ateng.solid.ext.ai.enabled";
    static final String BOOT_DOCUMENT_ENABLED_KEY = "ateng.boot.document.enabled";
    static final String BOOT_WORD_SPRING_EL_ENABLED_KEY = "ateng.boot.document.word.spring-el-enabled";
    static final String BOOT_WORD_SPRING_EL_STRICT_KEY = "ateng.boot.document.word.spring-el-strict";

    static final String BOOT_MAX_DOCUMENT_SIZE_KEY = "ateng.boot.document.max-document-size";
    static final String BOOT_PDF_DEFAULT_MAX_PAGES_KEY = "ateng.boot.document.pdf.default-max-render-pages";
    static final String BOOT_PDF_MAX_OPERATION_PAGES_KEY = "ateng.boot.document.pdf.max-operation-pages";
    static final String BOOT_PDF_FONT_SUBSET_ENABLED_KEY = "ateng.boot.document.pdf.font-subset-enabled";
    static final String BOOT_PDF_FONT_PATH_KEY = "ateng.boot.document.pdf.font-path";
    static final String BOOT_WORD_MIN_INFLATE_RATIO_KEY = "ateng.boot.document.word.min-inflate-ratio";
    static final String BOOT_WORD_MAX_ENTRY_SIZE_KEY = "ateng.boot.document.word.max-entry-size";
    static final String BOOT_WORD_MAX_ENTRY_COUNT_KEY = "ateng.boot.document.word.max-entry-count";
    static final String BOOT_GOTENBERG_ENABLED_KEY = "ateng.boot.document.converter.gotenberg.enabled";
    static final String BOOT_GOTENBERG_BASE_URL_KEY = "ateng.boot.document.converter.gotenberg.base-url";
    static final String BOOT_GOTENBERG_CONNECT_TIMEOUT_KEY = "ateng.boot.document.converter.gotenberg.connect-timeout";
    static final String BOOT_GOTENBERG_READ_TIMEOUT_KEY = "ateng.boot.document.converter.gotenberg.read-timeout";

    private static final String EXT_MAX_PDF_INPUT_BYTES_KEY = "ateng.solid.ext.document.max-pdf-input-bytes";
    private static final String EXT_MAX_PDF_PAGES_KEY = "ateng.solid.ext.document.max-pdf-pages";
    private static final String EXT_WATERMARK_FONT_PATH_KEY = "ateng.solid.ext.document.watermark-font-path";
    private static final String EXT_GOTENBERG_ENABLED_KEY = "ateng.solid.ext.document.gotenberg.enabled";
    private static final String EXT_GOTENBERG_BASE_URL_KEY = "ateng.solid.ext.document.gotenberg.base-url";
    private static final String EXT_GOTENBERG_CONNECT_TIMEOUT_KEY = "ateng.solid.ext.document.gotenberg.connect-timeout";
    private static final String EXT_GOTENBERG_READ_TIMEOUT_KEY = "ateng.solid.ext.document.gotenberg.read-timeout";

    @Override
    public int getOrder() {
        return ORDER;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (environment == null) {
            return;
        }
        MutablePropertySources propertySources = environment.getPropertySources();
        propertySources.remove(SECURITY_BASELINE_PROPERTY_SOURCE_NAME);
        propertySources.remove(DEFAULTS_PROPERTY_SOURCE_NAME);

        // 1. 无论开关状态如何，在最高优先级物理锁死 Word 模板 SpringEL 解析
        Map<String, Object> securityBaseline = new LinkedHashMap<>(2);
        securityBaseline.put(BOOT_WORD_SPRING_EL_ENABLED_KEY, false);
        securityBaseline.put(BOOT_WORD_SPRING_EL_STRICT_KEY, false);
        propertySources.addFirst(new MapPropertySource(SECURITY_BASELINE_PROPERTY_SOURCE_NAME, securityBaseline));

        // 2. 通过纯字符串键执行 ext.document || ext.ai 布尔 OR 开关推导
        boolean docOn = isTrue(environment, EXT_DOCUMENT_ENABLED_KEY);
        boolean aiOn = isTrue(environment, EXT_AI_ENABLED_KEY);

        Map<String, Object> defaults = new LinkedHashMap<>(16);
        defaults.put(BOOT_DOCUMENT_ENABLED_KEY, docOn || aiOn);
        if (docOn) {
            long maxPdfBytes = readPositiveLong(environment, EXT_MAX_PDF_INPUT_BYTES_KEY, 20_971_520L);
            int maxPdfPages = readPositiveInt(environment, EXT_MAX_PDF_PAGES_KEY, 50);
            String fontPath = readTrimmedText(environment, EXT_WATERMARK_FONT_PATH_KEY);
            boolean gotenbergOn = isTrue(environment, EXT_GOTENBERG_ENABLED_KEY);

            defaults.put(BOOT_MAX_DOCUMENT_SIZE_KEY, maxPdfBytes + "B");
            defaults.put(BOOT_PDF_DEFAULT_MAX_PAGES_KEY, maxPdfPages);
            defaults.put(BOOT_PDF_MAX_OPERATION_PAGES_KEY, maxPdfPages);
            defaults.put(BOOT_PDF_FONT_SUBSET_ENABLED_KEY, true);
            if (fontPath != null) {
                defaults.put(BOOT_PDF_FONT_PATH_KEY, fontPath);
            }
            defaults.put(BOOT_WORD_MIN_INFLATE_RATIO_KEY, 0.01d);
            defaults.put(BOOT_WORD_MAX_ENTRY_SIZE_KEY, "50MB");
            defaults.put(BOOT_WORD_MAX_ENTRY_COUNT_KEY, 10_000);
            defaults.put(BOOT_GOTENBERG_ENABLED_KEY, gotenbergOn);
            if (gotenbergOn) {
                String baseUrl = readTrimmedText(environment, EXT_GOTENBERG_BASE_URL_KEY);
                if (baseUrl != null) {
                    defaults.put(BOOT_GOTENBERG_BASE_URL_KEY, baseUrl);
                }
                String connectTimeout = readTrimmedText(environment, EXT_GOTENBERG_CONNECT_TIMEOUT_KEY);
                defaults.put(BOOT_GOTENBERG_CONNECT_TIMEOUT_KEY, connectTimeout != null ? connectTimeout : "5s");
                String readTimeout = readTrimmedText(environment, EXT_GOTENBERG_READ_TIMEOUT_KEY);
                defaults.put(BOOT_GOTENBERG_READ_TIMEOUT_KEY, readTimeout != null ? readTimeout : "60s");
            }
        }

        propertySources.addLast(new MapPropertySource(DEFAULTS_PROPERTY_SOURCE_NAME, defaults));
    }

    private static boolean isTrue(ConfigurableEnvironment environment, String key) {
        try {
            return Boolean.TRUE.equals(Binder.get(environment).bind(key, Boolean.class).orElse(null));
        } catch (Exception ex) {
            String raw = environment.getProperty(key);
            return StringUtils.hasText(raw) && Boolean.parseBoolean(raw.trim());
        }
    }

    private static long readPositiveLong(ConfigurableEnvironment environment, String key, long fallback) {
        try {
            Long bound = Binder.get(environment).bind(key, Long.class).orElse(null);
            if (bound != null && bound > 0L) {
                return bound;
            }
        } catch (Exception ignored) {
            String raw = environment.getProperty(key);
            if (StringUtils.hasText(raw)) {
                try {
                    long parsed = Long.parseLong(raw.trim());
                    if (parsed > 0L) {
                        return parsed;
                    }
                } catch (NumberFormatException ignoredAgain) {
                    return fallback;
                }
            }
        }
        return fallback;
    }

    private static int readPositiveInt(ConfigurableEnvironment environment, String key, int fallback) {
        try {
            Integer bound = Binder.get(environment).bind(key, Integer.class).orElse(null);
            if (bound != null && bound > 0) {
                return bound;
            }
        } catch (Exception ignored) {
            String raw = environment.getProperty(key);
            if (StringUtils.hasText(raw)) {
                try {
                    int parsed = Integer.parseInt(raw.trim());
                    if (parsed > 0) {
                        return parsed;
                    }
                } catch (NumberFormatException ignoredAgain) {
                    return fallback;
                }
            }
        }
        return fallback;
    }

    private static String readTrimmedText(ConfigurableEnvironment environment, String key) {
        try {
            String bound = Binder.get(environment).bind(key, String.class).orElse(null);
            if (StringUtils.hasText(bound)) {
                return bound.trim();
            }
        } catch (Exception ignored) {
            String raw = environment.getProperty(key);
            if (StringUtils.hasText(raw)) {
                return raw.trim();
            }
        }
        return null;
    }
}
