package io.github.atengk.solid.ext.job.local.enums;

import io.github.atengk.boot.core.annotation.EnumAlias;
import io.github.atengk.boot.core.enums.IBaseEnum;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 定时任务持久化生命周期状态枚举（镜像底座 {@code JobStatus} 编码）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Getter
@AllArgsConstructor
@EnumAlias("localJobStatus")
public enum LocalJobStatusEnum implements IBaseEnum<String> {

    /**
     * 运行中
     */
    RUNNING("RUNNING", "运行中"),

    /**
     * 已暂停
     */
    PAUSED("PAUSED", "已暂停");

    /**
     * 存储与接口编码
     */
    private final String code;

    /**
     * 前端展示中文标签
     */
    private final String label;
}
