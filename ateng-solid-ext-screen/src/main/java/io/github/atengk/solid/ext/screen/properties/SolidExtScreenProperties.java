package io.github.atengk.solid.ext.screen.properties;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * {@code ateng-solid-ext-screen} 实时数据大屏扩展配置属性模型（前缀 {@code ateng.solid.ext.screen}）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Getter
@Setter
@Validated
@ConfigurationProperties(prefix = "ateng.solid.ext.screen")
public class SolidExtScreenProperties {

    /**
     * 实时数据大屏扩展总开关（关闭态零装配、零建表、零菜单种子）
     */
    private boolean enabled = false;

    /**
     * WebSocket 实时推流开关（关闭时自动降级 HTTP 短轮询）
     */
    private boolean realtimeEnabled = false;

    /**
     * 是否注册内置 4 项零副作用演示指标（建议仅开发/演示环境开启）
     */
    private boolean demoMetricsEnabled = false;

    /**
     * 管理端与公开投屏端 WebSocket 一次性短票据有效期（秒，范围 5 ~ 60）
     */
    @Min(5)
    @Max(60)
    private int wsTicketTtlSeconds = 15;

    /**
     * 解锁后 X-Screen-Share-Token 最大有效秒数（受分享本身过期时间封顶，默认 2 小时）
     */
    @Min(60)
    private long shareAccessTtlSeconds = 7200L;

    /**
     * 单张大屏允许同时存在的未撤销且未删除分享数量上限
     */
    @Min(1)
    @Max(200)
    private int maxSharesPerScreen = 20;

    /**
     * 单个 ScreenSchema JSON 原始最大字节上限（默认 512KB）
     */
    @Min(4096)
    private int maxSchemaBytes = 524288;

    /**
     * 单张大屏最大卡片数量上限
     */
    @Min(1)
    @Max(200)
    private int maxWidgetsPerScreen = 50;

    /**
     * 后台采样调度扫描基础周期（毫秒）
     */
    @Min(500)
    private long samplingPollIntervalMs = 1000L;

    /**
     * 单次 SolidMetricDataProvider 指标采样隔离超时秒数
     */
    @Min(1)
    @Max(30)
    private int metricQueryTimeoutSeconds = 3;

    /**
     * 公开投屏查看口令连续输错锁定阈值
     */
    @Min(1)
    @Max(20)
    private int passcodeMaxAttempts = 5;

    /**
     * 公开投屏口令防爆破临时锁定时长（分钟）
     */
    @Min(1)
    @Max(1440)
    private int passcodeLockMinutes = 15;
}
