package io.github.atengk.solid.ext.i18n.runtime.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

import java.util.Locale;

/**
 * 企业动态多语言国际化治理（{@code ext-i18n}）强类型配置属性。
 *
 * <p>默认保持 {@code enabled = false} 遵循双层可选规约；严禁在业务代码中使用 {@code @Value} 或 {@code @RefreshScope}。</p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@ConfigurationProperties(prefix = "ateng.solid.ext.i18n")
public class SolidExtI18nProperties {

    /**
     * 系统兜底默认语种标签（归一化 BCP-47）
     */
    public static final String DEFAULT_LOCALE = "zh-CN";

    /**
     * 运行期总开关（默认关闭，开启后自动联动 {@code ateng.boot.i18n.enabled}）
     */
    private boolean enabled = false;

    /**
     * 系统默认兜底语种（归一化 BCP-47）
     */
    private String defaultLocale = DEFAULT_LOCALE;

    /**
     * 单次 JSON 导入最大字节数（默认 2MB）
     */
    private long maxJsonImportBytes = 2_097_152L;

    /**
     * 单次 JSON 嵌套导入最大层级深度（默认 10）
     */
    private int maxJsonImportDepth = 10;

    /**
     * 单次 JSON/Excel 批量导入最大条数（默认 5,000）
     */
    private int maxImportRows = 5000;

    /**
     * 单次 Excel 导入最大字节数（默认 5MB）
     */
    private long maxExcelImportBytes = 5_242_880L;

    /**
     * 词条键名最大字符长度（默认 191，对齐唯一索引长度）
     */
    private int maxKeyLength = 191;

    /**
     * 词条值最大字符长度（默认 4,000）
     */
    private int maxValueLength = 4000;

    /**
     * 持有权威数据库 Loader 的宿主是否在启动就绪后异步预热 L2 缓存（默认开启）
     */
    private boolean warmupOnStartup = true;

    /**
     * 使用纯 JDK {@link Locale#forLanguageTag(String)} 规范化默认语种标签，避免在无库运行时切片引入 Servlet/WebMVC 类。
     *
     * @return 归一化后的 BCP-47 语种标签；为空或非法时回退 {@value #DEFAULT_LOCALE}
     */
    public String resolveNormalizedDefaultLocale() {
        return normalizeLocaleTag(this.defaultLocale);
    }

    /**
     * 使用纯 JDK 将候选语种标签归一化为标准 BCP-47 标签。
     *
     * @param rawTag 原始语种标签，允许为 {@code null} 或包含下划线分隔符
     * @return 归一化后的标签；为空或解析为 {@code und} 时回退 {@value #DEFAULT_LOCALE}
     */
    public static String normalizeLocaleTag(String rawTag) {
        if (!StringUtils.hasText(rawTag)) {
            return DEFAULT_LOCALE;
        }
        String candidate = rawTag.trim().replace('_', '-');
        Locale locale = Locale.forLanguageTag(candidate);
        String normalized = locale.toLanguageTag();
        if (!StringUtils.hasText(normalized) || "und".equalsIgnoreCase(normalized)) {
            return DEFAULT_LOCALE;
        }
        return normalized;
    }
}
