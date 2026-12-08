package io.github.atengk.solid.ext.job.local.enums;

import io.github.atengk.boot.core.annotation.EnumAlias;
import io.github.atengk.boot.core.enums.IBaseEnum;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * SaaS 多租户定时任务调度模态枚举（镜像底座 {@code JobTenantMode} 编码）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Getter
@AllArgsConstructor
@EnumAlias("localJobTenantMode")
public enum LocalJobTenantModeEnum implements IBaseEnum<String> {

    /**
     * 忽略多租户过滤（系统平台全局视角）
     */
    IGNORE("IGNORE", "忽略租户"),

    /**
     * 人工手动触发通过独立目标租户参数指定单租户上下文执行
     */
    PARAM("PARAM", "指定单租户"),

    /**
     * 调度自动轮询全部有效租户依次隔离执行
     */
    ITERATE("ITERATE", "全租户轮询");

    /**
     * 存储与接口编码
     */
    private final String code;

    /**
     * 前端展示中文标签
     */
    private final String label;
}
