package io.github.atengk.solid.ext.pay.env;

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
 * {@code ext-pay} 与 {@code ateng-boot-pay} 底座单开关联动环境后置处理器。
 * <p>
 * 在最低优先级默认属性源中联动 {@code ateng.boot.pay.enabled}，并强制默认关闭底座内置无鉴权回调控制器、
 * 转账、分账及默认商户回退，杜绝多租户资金串户与旁路入口暴露；用户显式高优先级配置仍可覆盖。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class ExtPayEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /**
     * 支付扩展低优先级默认属性源名称
     */
    public static final String DEFAULTS_PROPERTY_SOURCE_NAME = "atengSolidExtPayDefaults";

    /**
     * 执行优先级
     */
    public static final int ORDER = Ordered.LOWEST_PRECEDENCE - 15;

    static final String EXT_PAY_ENABLED_KEY = "ateng.solid.ext.pay.enabled";
    static final String BOOT_PAY_ENABLED_KEY = "ateng.boot.pay.enabled";
    static final String BOOT_PAY_CALLBACK_ENABLED_KEY = "ateng.boot.pay.callback.enabled";
    static final String BOOT_PAY_CALLBACK_ALLOW_DEFAULT_ROUTE_KEY = "ateng.boot.pay.callback.allow-default-route";
    static final String BOOT_PAY_TRANSFER_ENABLED_KEY = "ateng.boot.pay.transfer.enabled";
    static final String BOOT_PAY_PROFIT_SHARING_ENABLED_KEY = "ateng.boot.pay.profit-sharing.enabled";
    static final String BOOT_PAY_REGISTRY_FALLBACK_KEY = "ateng.boot.pay.registry.fallback-to-default";
    static final String BOOT_PAY_WECHAT_ENABLED_KEY = "ateng.boot.pay.wechat.enabled";
    static final String BOOT_PAY_ALIPAY_ENABLED_KEY = "ateng.boot.pay.alipay.enabled";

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
        propertySources.remove(DEFAULTS_PROPERTY_SOURCE_NAME);

        boolean payEnabled = isTrue(environment, EXT_PAY_ENABLED_KEY);

        Map<String, Object> defaults = new LinkedHashMap<>(8);
        defaults.put(BOOT_PAY_ENABLED_KEY, payEnabled);
        defaults.put(BOOT_PAY_CALLBACK_ENABLED_KEY, false);
        defaults.put(BOOT_PAY_CALLBACK_ALLOW_DEFAULT_ROUTE_KEY, false);
        defaults.put(BOOT_PAY_TRANSFER_ENABLED_KEY, false);
        defaults.put(BOOT_PAY_PROFIT_SHARING_ENABLED_KEY, false);
        defaults.put(BOOT_PAY_REGISTRY_FALLBACK_KEY, false);
        if (payEnabled) {
            defaults.put(BOOT_PAY_WECHAT_ENABLED_KEY, true);
            defaults.put(BOOT_PAY_ALIPAY_ENABLED_KEY, true);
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
}
