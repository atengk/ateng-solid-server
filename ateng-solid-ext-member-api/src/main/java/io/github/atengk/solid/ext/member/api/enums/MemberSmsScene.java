package io.github.atengk.solid.ext.member.api.enums;

import java.util.Locale;

/**
 * C 端会员短信验证码业务场景枚举（纯内部契约枚举，不实现 {@code IBaseEnum} 以免暴露至管理端字典端点）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
public enum MemberSmsScene {

    /**
     * 短信验证码登录或注册
     */
    LOGIN("login"),

    /**
     * 已登录会员自助绑定或更换手机号
     */
    BIND_PHONE("bind_phone"),

    /**
     * 已登录会员即时自助注销账号二次确认
     */
    DELETE_ACCOUNT("delete_account");

    private final String keySegment;

    MemberSmsScene(String keySegment) {
        this.keySegment = keySegment;
    }

    /**
     * 获取用于拼装缓存与频控键的小写场景片段。
     *
     * @return 小写场景标识
     */
    public String keySegment() {
        return keySegment;
    }

    /**
     * 解析外部传入的场景编码；为空或空白时默认回落 {@link #LOGIN}。
     *
     * @param code 场景编码（大小写不敏感）
     * @return 对应场景枚举
     * @throws IllegalArgumentException 当编码不属于已知场景时抛出
     */
    public static MemberSmsScene fromCode(String code) {
        if (code == null || code.isBlank()) {
            return LOGIN;
        }
        String normalized = code.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "LOGIN" -> LOGIN;
            case "BIND_PHONE" -> BIND_PHONE;
            case "DELETE_ACCOUNT" -> DELETE_ACCOUNT;
            default -> throw new IllegalArgumentException("不支持的会员短信验证码场景: " + code);
        };
    }
}
