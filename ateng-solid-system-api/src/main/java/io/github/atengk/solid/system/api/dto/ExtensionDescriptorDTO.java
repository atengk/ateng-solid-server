package io.github.atengk.solid.system.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.Map;

/**
 * 跨模块可插拔扩展元数据契约对象（用于单体内部收集与 Cloud 跨壳并集聚合）。
 *
 * @author Ateng
 * @since 2026-12-03
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExtensionDescriptorDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 扩展唯一标识（小写字母数字或连字符）
     */
    private String extensionId;

    /**
     * 是否允许在未登录前置配置接口暴露
     */
    private boolean exposeBeforeLogin;

    /**
     * 登录前公开扩展元数据（仅在 {@code exposeBeforeLogin=true} 时使用）
     */
    @Builder.Default
    private Map<String, Object> beforeLoginMetadata = Collections.emptyMap();

    /**
     * 前端入口是否仅限单体模式展示
     */
    private boolean monolithOnlyForFrontend;

    /**
     * 个人侧能力是否受多租户套餐菜单权限门禁控制
     */
    private boolean tenantPackageGated;
}
