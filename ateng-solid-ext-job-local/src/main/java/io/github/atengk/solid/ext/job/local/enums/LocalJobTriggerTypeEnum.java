package io.github.atengk.solid.ext.job.local.enums;

import io.github.atengk.boot.core.annotation.EnumAlias;
import io.github.atengk.boot.core.enums.IBaseEnum;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 定时任务触发类型枚举（镜像底座 {@code TriggerType} 编码）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Getter
@AllArgsConstructor
@EnumAlias("localJobTriggerType")
public enum LocalJobTriggerTypeEnum implements IBaseEnum<String> {

    /**
     * Cron 表达式调度
     */
    CRON("CRON", "Cron表达式"),

    /**
     * 固定频率间隔调度
     */
    FIXED_RATE("FIXED_RATE", "固定频率"),

    /**
     * 固定延迟间隔调度
     */
    FIXED_DELAY("FIXED_DELAY", "固定延迟"),

    /**
     * 管理台人工手动单次触发
     */
    MANUAL("MANUAL", "手动触发");

    /**
     * 存储与接口编码
     */
    private final String code;

    /**
     * 前端展示中文标签
     */
    private final String label;
}
