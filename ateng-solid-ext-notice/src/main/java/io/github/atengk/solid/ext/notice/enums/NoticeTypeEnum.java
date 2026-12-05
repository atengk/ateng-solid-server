package io.github.atengk.solid.ext.notice.enums;

import io.github.atengk.boot.core.annotation.EnumAlias;
import io.github.atengk.boot.core.enums.IBaseEnum;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 通知体裁枚举（与投递范围正交）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Getter
@AllArgsConstructor
@EnumAlias("noticeType")
public enum NoticeTypeEnum implements IBaseEnum<String> {

    /**
     * 公告
     */
    ANNOUNCEMENT("ANNOUNCEMENT", "公告"),

    /**
     * 站内信
     */
    MESSAGE("MESSAGE", "站内信");

    /**
     * 存储与接口传输编码
     */
    private final String code;

    /**
     * 前端展示中文标签
     */
    private final String label;
}
