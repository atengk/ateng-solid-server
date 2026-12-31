package io.github.atengk.solid.ext.portal.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 门户站点运行状态枚举（{@code 1} 在线，{@code 0} 维护下线）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@RequiredArgsConstructor
public enum PortalSiteStatusEnum {

    /**
     * 维护下线（拦截公开访问并返回 503，后台与草稿预览仍可访问）
     */
    MAINTENANCE(0, "维护下线"),

    /**
     * 正常在线
     */
    ONLINE(1, "正常在线");

    private final Integer code;
    private final String desc;

    /**
     * 根据数值状态码解析枚举，未匹配返回 {@code null}。
     *
     * @param code 数值状态码
     * @return 对应枚举或 {@code null}
     */
    public static PortalSiteStatusEnum fromCode(Integer code) {
        if (code == null) {
            return null;
        }
        for (PortalSiteStatusEnum value : values()) {
            if (value.code.equals(code)) {
                return value;
            }
        }
        return null;
    }
}
