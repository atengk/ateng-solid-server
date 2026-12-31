package io.github.atengk.solid.ext.portal.properties;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * 企业官网与多租户 CMS 内容门户扩展强类型配置属性（配置前缀：{@code ateng.solid.ext.portal}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "ateng.solid.ext.portal")
public class SolidExtPortalProperties {

    /**
     * 默认公开图片单张体积上限（5MB，对齐全局 Multipart 防 OOM 基线）
     */
    public static final long DEFAULT_IMAGE_MAX_SIZE_BYTES = 5L * 1024 * 1024;

    /**
     * 默认公开资料单文件体积上限（50MB，走原始二进制流直传）
     */
    public static final long DEFAULT_DOWNLOAD_MAX_SIZE_BYTES = 50L * 1024 * 1024;

    /**
     * 门户扩展总开关（默认关闭，遵守双层可选装配原则）
     */
    private boolean enabled = false;

    /**
     * 是否允许未命中绑定域名时按 {@code X-Portal-Site-Code} / {@code ?siteCode=} 兜底解析站点
     * （开发与测试环境默认开启，生产环境默认关闭）
     */
    private boolean allowSiteCodeFallback = false;

    /**
     * 是否允许绑定 {@code .test} / {@code .local} 等保留测试后缀域名
     * （开发与测试环境默认开启，生产环境由启动守卫强制熔断禁止）
     */
    private boolean allowLocalTestDomains = false;

    /**
     * 可选公开对象存储或 CDN 访问基址（如 {@code https://cdn.example.com}；留空或本地存储自动降级预签名）
     */
    private String publicBaseUrl = "";

    /**
     * 草稿预览令牌（{@code ptk_}）有效期（默认 10 分钟，有效期内允许重复刷新）
     */
    private Duration previewTokenTtl = Duration.ofMinutes(10);

    /**
     * 域名映射本机 L1 缓存 TTL（默认 30 秒，严禁缓存租户可用态或套餐授权）
     */
    private Duration domainCacheL1Ttl = Duration.ofSeconds(30);

    /**
     * 域名映射共享 Redis L2 缓存 TTL（默认 10 分钟）
     */
    private Duration domainCacheL2Ttl = Duration.ofMinutes(10);

    /**
     * 未绑定域名负缓存 TTL（默认 60 秒）
     */
    private Duration negativeCacheTtl = Duration.ofSeconds(60);

    /**
     * 公开站点引导与首页快照共享 L2 缓存 TTL（默认 15 分钟）
     */
    private Duration snapshotCacheL2Ttl = Duration.ofMinutes(15);

    /**
     * 定时发布扫描轮询周期（默认 60 秒）
     */
    private Duration schedulePublishInterval = Duration.ofSeconds(60);

    /**
     * 浏览量与下载量异步回库刷新周期（默认 60 秒）
     */
    private Duration counterFlushInterval = Duration.ofSeconds(60);

    /**
     * 公开媒体与资料下载配置分组
     */
    private MediaProperties media = new MediaProperties();

    /**
     * 匿名商机留资与五层防刷配置分组
     */
    private LeadProperties lead = new LeadProperties();

    /**
     * 公开媒体与资料下载子配置。
     */
    @Getter
    @Setter
    public static class MediaProperties {

        /**
         * 公开图片单张体积上限（字节，默认 5MB）
         */
        private long imageMaxSizeBytes = DEFAULT_IMAGE_MAX_SIZE_BYTES;

        /**
         * 公开下载资料单文件体积上限（字节，默认 50MB）
         */
        private long downloadMaxSizeBytes = DEFAULT_DOWNLOAD_MAX_SIZE_BYTES;

        /**
         * 公开图片降级预签名内联有效期（默认 2 小时）
         */
        private Duration imagePresignTtl = Duration.ofHours(2);

        /**
         * 公开下载资料降级预签名附件有效期（默认 30 分钟）
         */
        private Duration downloadPresignTtl = Duration.ofMinutes(30);

        /**
         * 同 IP 同下载资源去重计数时间窗（默认 60 秒）
         */
        private Duration downloadCountDedupTtl = Duration.ofSeconds(60);
    }

    /**
     * 匿名商机留资防刷与导出子配置。
     */
    @Getter
    @Setter
    public static class LeadProperties {

        /**
         * 商机留资子功能开关（默认开启）
         */
        private boolean enabled = true;

        /**
         * 匿名留资场景隔离图形验证码开关（默认开启）
         */
        private boolean captchaEnabled = true;

        /**
         * 同一归一化联系方式每小时允许提交上限（防手机号/邮箱轰炸，默认 3 次）
         */
        private int contactHashHourlyLimit = 3;

        /**
         * 应用层短窗 IP 限流窗口秒数（默认 60 秒）
         */
        private int ipShortWindowSeconds = 60;

        /**
         * 应用层短窗 IP 限流次数上限（默认 3 次）
         */
        private int ipShortWindowLimit = 3;

        /**
         * 应用层长窗 IP 限流窗口秒数（默认 3600 秒）
         */
        private int ipLongWindowSeconds = 3600;

        /**
         * 应用层长窗 IP 限流次数上限（默认 20 次）
         */
        private int ipLongWindowLimit = 20;

        /**
         * 管理端同步流式 Excel 导出最大行数硬上限（默认 10000 行）
         */
        private int exportMaxRows = 10_000;
    }
}
