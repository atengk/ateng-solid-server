package io.github.atengk.solid.ext.openapi.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 开发期接口文档可插拔扩展强类型配置属性。
 *
 * @author Ateng
 * @since 2026-12-06
 */
@Data
@ConfigurationProperties(prefix = "ateng.solid.ext.openapi")
public class SolidExtOpenApiProperties {

    /**
     * 扩展总开关（代码与默认配置统一默认为 false）
     */
    private boolean enabled = false;

    /**
     * 文档主标题（纳入可白标替换配置边界）
     */
    private String title = "企业管理后台接口文档";

    /**
     * 文档摘要说明
     */
    private String description = "管理端认证、系统管理与可插拔扩展接口契约（仅限开发与测试环境启用）";

    /**
     * 文档版本号
     */
    private String version = "v1";

    /**
     * 是否自动隐藏零控制器的空白分组（默认开启）
     */
    private boolean hideEmptyGroups = true;
}
