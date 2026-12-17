package io.github.atengk.solid.ext.i18n.runtime.descriptor;

import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.ext.i18n.runtime.properties.SolidExtI18nProperties;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@code ext-i18n} 扩展单源描述符：登录前零数据库、零跨服 RPC 透出静态语言资源入口，且不受租户套餐门禁阻断。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class SolidI18nExtensionDescriptor implements SolidExtensionDescriptor {

    /**
     * 扩展唯一标识
     */
    public static final String EXTENSION_ID = "i18n";

    /**
     * 公开启用语种列表端点路径
     */
    public static final String PUBLIC_LANGUAGES_PATH = "/public/ext/i18n/languages";

    /**
     * 公开前端 UI 词条包端点路径
     */
    public static final String PUBLIC_BUNDLE_PATH = "/public/ext/i18n/bundle";

    private final SolidExtI18nProperties properties;

    /**
     * 构建多语言扩展描述符。
     *
     * @param properties 多语言扩展配置属性；为空时回退默认属性
     */
    public SolidI18nExtensionDescriptor(SolidExtI18nProperties properties) {
        this.properties = properties != null ? properties : new SolidExtI18nProperties();
    }

    @Override
    public String getExtensionId() {
        return EXTENSION_ID;
    }

    @Override
    public boolean exposeBeforeLogin() {
        return true;
    }

    @Override
    public boolean isMonolithOnlyForFrontend() {
        return false;
    }

    @Override
    public boolean isTenantPackageGated() {
        return false;
    }

    @Override
    public Map<String, Object> getBeforeLoginMetadata() {
        Map<String, Object> metadata = new LinkedHashMap<>(3);
        metadata.put("defaultLocale", properties.resolveNormalizedDefaultLocale());
        metadata.put("languagesPath", PUBLIC_LANGUAGES_PATH);
        metadata.put("bundlePath", PUBLIC_BUNDLE_PATH);
        return Collections.unmodifiableMap(metadata);
    }
}
