package io.github.atengk.solid.ext.job.local.enums;

import io.github.atengk.boot.core.annotation.EnumAlias;
import io.github.atengk.boot.core.enums.IBaseEnum;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 定时任务在当前节点调度引擎中的注册运行态枚举。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Getter
@AllArgsConstructor
@EnumAlias("jobRuntimeState")
public enum JobRuntimeStateEnum implements IBaseEnum<String> {

    /**
     * 已正常装配到调度引擎
     */
    REGISTERED("REGISTERED", "正常调度"),

    /**
     * 代码已移除 {@code @LocalJob} 注解的静态孤儿记录（仅限只读或软删清理）
     */
    UNREGISTERED("UNREGISTERED", "注解已移除"),

    /**
     * 动态任务声明的白名单处理器当前未在容器中注册
     */
    MISSING_HANDLER("MISSING_HANDLER", "处理器缺失");

    /**
     * 接口传输编码
     */
    private final String code;

    /**
     * 前端展示中文标签
     */
    private final String label;
}
