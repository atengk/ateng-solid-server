package io.github.atengk.solid.ext.notice.enums;

import io.github.atengk.boot.core.annotation.EnumAlias;
import io.github.atengk.boot.core.enums.IBaseEnum;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 通知生命周期状态枚举。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Getter
@AllArgsConstructor
@EnumAlias("noticeStatus")
public enum NoticeStatusEnum implements IBaseEnum<String> {

    /**
     * 草稿（可编辑、可删除）
     */
    DRAFT("DRAFT", "草稿"),

    /**
     * 待发布定时态（可编辑、可退回草稿、不可直接删除）
     */
    SCHEDULED("SCHEDULED", "待发布"),

    /**
     * 已发布（只读、可撤回、不可删除）
     */
    PUBLISHED("PUBLISHED", "已发布"),

    /**
     * 已撤回不可逆终态（立即对全员收件箱隐身、可删除）
     */
    REVOKED("REVOKED", "已撤回");

    /**
     * 存储与接口传输编码
     */
    private final String code;

    /**
     * 前端展示中文标签
     */
    private final String label;
}
