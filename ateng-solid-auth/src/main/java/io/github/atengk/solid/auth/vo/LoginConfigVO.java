package io.github.atengk.solid.auth.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 登录前置最小能力探测响应视图对象（对应匿名 {@code GET /admin/auth/login-config}）。
 *
 * @author Ateng
 * @since 2026-12-03
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LoginConfigVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 是否开启 SaaS 多租户模式
     */
    private boolean tenantEnabled;

    /**
     * 是否开启登录图形验证码
     */
    private boolean captchaEnabled;

    /**
     * 当前管理端已启用的登录授权模式集合（例如 {@code ["password"]}）
     */
    @Builder.Default
    private List<String> enabledGrantTypes = Collections.emptyList();

    /**
     * 显式声明登录前可见的扩展元数据列表（绝不包含后台非登录扩展）
     */
    @Builder.Default
    private List<LoginExtensionVO> loginExtensions = Collections.emptyList();

    /**
     * 登录前扩展公开元数据载体。
     *
     * @author Ateng
     * @since 2026-12-03
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LoginExtensionVO implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        /**
         * 扩展唯一标识
         */
        private String id;

        /**
         * 允许匿名读取的扩展元数据
         */
        @Builder.Default
        private Map<String, Object> metadata = Collections.emptyMap();
    }
}
