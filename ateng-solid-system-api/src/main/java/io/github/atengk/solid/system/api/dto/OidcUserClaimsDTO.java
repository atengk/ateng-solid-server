package io.github.atengk.solid.system.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * OIDC 身份源专用轻量用户声明传输对象，按已授权 Scope 携带联系字段并附带实时用户与租户可用态（零部门/岗位冗余联表）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = {"email", "phone"})
public class OidcUserClaimsDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 用户主键（映射 OIDC {@code sub}）
     */
    private Long userId;

    /**
     * 用户真实归属租户主键
     */
    private Long tenantId;

    /**
     * 用户归属租户编码
     */
    private String tenantCode;

    /**
     * 归属租户当前是否处于可用状态（未删除、启用且未过期）
     */
    private boolean tenantAvailable;

    /**
     * 用户账号当前是否处于启用状态
     */
    private boolean userEnabled;

    /**
     * 登录用户名
     */
    private String username;

    /**
     * 用户昵称
     */
    private String nickname;

    /**
     * 头像预览地址或对象键（为空时返回 {@code null}）
     */
    private String avatarUrl;

    /**
     * 性别字典值（对齐 {@code sys_user_gender}）
     */
    private String gender;

    /**
     * 按需解密后的电子邮箱（未授权 {@code email} Scope 时为 {@code null}）
     */
    private String email;

    /**
     * 按需解密后的手机号码（未授权 {@code phone} Scope 时为 {@code null}）
     */
    private String phone;

    /**
     * 用户记录最近更新时间
     */
    private LocalDateTime updateTime;
}
