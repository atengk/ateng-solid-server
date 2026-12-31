package io.github.atengk.solid.ext.portal.enums;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Locale;

/**
 * 门户内容条目单行四态发布状态机枚举。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@RequiredArgsConstructor
public enum PortalEntryStatusEnum {

    /**
     * 草稿
     */
    DRAFT("DRAFT", "草稿"),

    /**
     * 定时发布（到点后由扫表任务 CAS 推进为已发布）
     */
    SCHEDULED("SCHEDULED", "定时发布"),

    /**
     * 已发布（对公网访客可见，编辑保存即时生效）
     */
    PUBLISHED("PUBLISHED", "已发布"),

    /**
     * 已下线
     */
    OFFLINE("OFFLINE", "已下线");

    private final String code;
    private final String label;

    /**
     * 按编码忽略大小写解析状态枚举。
     *
     * @param code 原始状态编码
     * @return 匹配的枚举，非法返回 {@code null}
     */
    public static PortalEntryStatusEnum fromCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        String normalized = code.trim().toUpperCase(Locale.ROOT);
        for (PortalEntryStatusEnum value : values()) {
            if (value.code.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
