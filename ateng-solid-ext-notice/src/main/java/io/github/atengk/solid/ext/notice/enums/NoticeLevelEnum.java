package io.github.atengk.solid.ext.notice.enums;

import io.github.atengk.boot.core.annotation.EnumAlias;
import io.github.atengk.boot.core.enums.IBaseEnum;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 通知重要程度枚举。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Getter
@AllArgsConstructor
@EnumAlias("noticeLevel")
public enum NoticeLevelEnum implements IBaseEnum<String> {

    /**
     * 普通级别
     */
    NORMAL("NORMAL", "普通"),

    /**
     * 重要级别
     */
    IMPORTANT("IMPORTANT", "重要"),

    /**
     * 紧急级别
     */
    URGENT("URGENT", "紧急");

    /**
     * 存储与接口传输编码
     */
    private final String code;

    /**
     * 前端展示中文标签
     */
    private final String label;
}
