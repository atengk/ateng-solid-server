package io.github.atengk.solid.ext.job.enums;

import java.util.Locale;

/**
 * 分布式任务调度扩展（{@code ext-job}）运行模式枚举（配置键 {@code ateng.solid.ext.job.mode}）。
 * <p>
 * 对齐上游 {@code ateng-job} 双 Starter 原生互斥契约（{@code ateng.job.mode}）：
 * 1. {@link #EMBEDDED}（默认）：内嵌调度引擎、执行器与单 Jar 控制台，复用宿主数据源并直挂同源控制面，零额外进程开箱即用；
 * 2. {@link #REMOTE}：零数据库远程 Pull 执行器 + 同源受权控制台 BFF 反向代理，对接独立部署的外置 {@code ateng-job-server}。
 * </p>
 *
 * @author Ateng
 * @since 2027-01-01
 */
public enum ExtJobMode {

    /**
     * 内嵌模式（默认）：同进程装配调度器、执行器与控制台，复用宿主数据源自动维护 {@code ateng_job_*} 表
     */
    EMBEDDED("embedded"),

    /**
     * 外接独立服务端模式：进程内仅运行零库远程执行器与同源受权控制台 BFF 反向代理
     */
    REMOTE("remote");

    private final String configValue;

    ExtJobMode(String configValue) {
        this.configValue = configValue;
    }

    /**
     * 返回对齐上游 {@code ateng.job.mode} 的标准小写配置值（{@code embedded} / {@code remote}）。
     *
     * @return 标准小写配置值
     */
    public String configValue() {
        return configValue;
    }

    /**
     * 解析原始模式配置（忽略大小写与首尾空白；缺省或空白回落为 {@link #EMBEDDED}，非法取值快速失败）。
     *
     * @param raw 原始配置值
     * @return 规范化后的 {@link ExtJobMode}
     * @throws IllegalArgumentException 取值不在 {@code embedded} / {@code remote} 范围内时抛出
     */
    public static ExtJobMode parse(String raw) {
        if (raw == null) {
            return EMBEDDED;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return EMBEDDED;
        }
        return switch (trimmed.toLowerCase(Locale.ROOT)) {
            case "embedded" -> EMBEDDED;
            case "remote" -> REMOTE;
            default -> throw new IllegalArgumentException(
                    "非法的 ateng.solid.ext.job.mode 配置值: [" + raw
                            + "]；仅允许 embedded（默认内嵌）或 remote（外接独立调度中心）"
            );
        };
    }
}
