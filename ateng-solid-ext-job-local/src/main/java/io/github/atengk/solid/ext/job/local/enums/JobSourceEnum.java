package io.github.atengk.solid.ext.job.local.enums;

import io.github.atengk.boot.core.annotation.EnumAlias;
import io.github.atengk.boot.core.enums.IBaseEnum;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 定时任务来源枚举。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Getter
@AllArgsConstructor
@EnumAlias("jobSource")
public enum JobSourceEnum implements IBaseEnum<String> {

    /**
     * 代码静态注解任务
     */
    STATIC("STATIC", "静态注解"),

    /**
     * 白名单控制台动态任务
     */
    DYNAMIC("DYNAMIC", "白名单动态");

    /**
     * 存储与接口编码
     */
    private final String code;

    /**
     * 前端展示中文标签
     */
    private final String label;
}
