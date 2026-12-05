package io.github.atengk.solid.ext.notice.enums;

import io.github.atengk.boot.core.annotation.EnumAlias;
import io.github.atengk.boot.core.enums.IBaseEnum;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 通知投递范围类型枚举。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Getter
@AllArgsConstructor
@EnumAlias("noticeTargetType")
public enum NoticeTargetTypeEnum implements IBaseEnum<String> {

    /**
     * 租户全员零扇出广播
     */
    ALL("ALL", "全员"),

    /**
     * 指定部门（含子孙部门树自动展开）
     */
    DEPT("DEPT", "指定部门"),

    /**
     * 指定角色下正常在职员工
     */
    ROLE("ROLE", "指定角色"),

    /**
     * 指定人员主键集合
     */
    USER("USER", "指定人员");

    /**
     * 存储与接口传输编码
     */
    private final String code;

    /**
     * 前端展示中文标签
     */
    private final String label;
}
