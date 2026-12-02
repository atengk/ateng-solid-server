package io.github.atengk.solid.common.spi.extension;

import java.util.Collections;
import java.util.Map;

/**
 * 可插拔官方或行业扩展单源描述符 SPI（仅在对应扩展运行开关启用时向容器注册 Bean）。
 *
 * @author Ateng
 * @since 2026-12-03
 */
public interface SolidExtensionDescriptor {

    /**
     * 返回扩展唯一标识（小写字母数字或连字符，例如 {@code "file"}、{@code "notice"}、{@code "openapi"}）。
     *
     * @return 非空扩展标识
     */
    String getExtensionId();

    /**
     * 指示该扩展是否允许在未登录前置配置端点（{@code GET /admin/auth/login-config}）中暴露元数据。
     *
     * @return 仅登录方式类扩展按需返回 {@code true}，默认 {@code false}
     */
    default boolean exposeBeforeLogin() {
        return false;
    }

    /**
     * 返回登录前公开扩展元数据（仅当 {@link #exposeBeforeLogin()} 为 {@code true} 时下发给未登录登录页）。
     *
     * @return 可序列化的只读元数据映射，默认空映射
     */
    default Map<String, Object> getBeforeLoginMetadata() {
        return Collections.emptyMap();
    }

    /**
     * 指示该扩展前端入口是否仅在单体模式（{@code bootstrap}）对统一后台可见（如开发期同源内嵌文档）。
     *
     * @return 仅单体可见返回 {@code true}，默认 {@code false}
     */
    default boolean isMonolithOnlyForFrontend() {
        return false;
    }

    /**
     * 指示该扩展在开启多租户模式后，个人侧能力是否受登录人归属租户套餐权限门禁约束。
     *
     * @return 受租户套餐约束返回 {@code true}，默认 {@code false}
     */
    default boolean isTenantPackageGated() {
        return false;
    }
}
