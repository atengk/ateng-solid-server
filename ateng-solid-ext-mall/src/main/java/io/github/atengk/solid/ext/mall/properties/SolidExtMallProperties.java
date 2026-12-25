package io.github.atengk.solid.ext.mall.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.time.LocalDateTime;

/**
 * 精简示范精品商城（{@code ext-mall}）强类型配置属性（前缀 {@code ateng.solid.ext.mall}，默认全关）。
 *
 * @author Ateng
 * @since 2026-12-25
 */
@Data
@ConfigurationProperties(prefix = "ateng.solid.ext.mall")
public class SolidExtMallProperties {

    /**
     * 默认未支付订单超时关闭分钟数
     */
    public static final int DEFAULT_ORDER_EXPIRE_MINUTES = 30;

    /**
     * 非生产秒级超时覆写允许的最小值（秒）
     */
    public static final int MIN_ORDER_EXPIRE_SECONDS_OVERRIDE = 5;

    /**
     * 非生产秒级超时覆写允许的最大值（秒）
     */
    public static final int MAX_ORDER_EXPIRE_SECONDS_OVERRIDE = 3600;

    /**
     * 默认发货后自动确认收货天数
     */
    public static final int DEFAULT_AUTO_RECEIVE_DAYS = 7;

    /**
     * 默认确认收货后允许发起售后窗口天数
     */
    public static final int DEFAULT_AFTER_SALE_WINDOW_DAYS = 7;

    /**
     * 默认单张图片上传字节上限（5MB）
     */
    public static final long DEFAULT_MEDIA_MAX_SIZE_BYTES = 5L * 1024 * 1024;

    /**
     * 扩展总开关（默认关闭）
     */
    private boolean enabled = false;

    /**
     * 非生产 C 端模拟确认支付开关（默认关闭）
     */
    private boolean mockPayEnabled = false;

    /**
     * 生产环境 Mock 熔断开关（生产须永久保持 false）
     */
    private boolean allowMockInProd = false;

    /**
     * 可选逻辑商户编码覆写，留空交由 ext-pay 自动路由租户默认启用商户
     */
    private String payMerchantCode = "";

    /**
     * 可选公开运营素材外链基础 URL（非 local 存储时用于直链拼接，禁止包含查询参数或片段）
     */
    private String publicBaseUrl = "";

    /**
     * 未支付订单超时关闭分钟数（有效范围 [5, 1440]）
     */
    private int orderExpireMinutes = DEFAULT_ORDER_EXPIRE_MINUTES;

    /**
     * 非生产秒级超时覆写（0 表示关闭并沿用 orderExpireMinutes；正数夹紧 [5, 3600] 秒；生产启动期硬熔断）
     */
    private int orderExpireSecondsOverride = 0;

    /**
     * 发货后无在途售后自动确认收货天数（0 表示关闭，有效范围 [0, 90]）
     */
    private int autoReceiveDays = DEFAULT_AUTO_RECEIVE_DAYS;

    /**
     * 确认收货后允许发起退货退款窗口天数（0 表示关闭，有效范围 [0, 90]）
     */
    private int afterSaleWindowDays = DEFAULT_AFTER_SALE_WINDOW_DAYS;

    /**
     * 三合一维护扫表调度器配置
     */
    private SchedulerProperties scheduler = new SchedulerProperties();

    /**
     * C 端交易与容量上限配置
     */
    private LimitsProperties limits = new LimitsProperties();

    /**
     * 独立媒体存储守卫配置
     */
    private MediaProperties media = new MediaProperties();

    /**
     * 规范化并校验公开素材基础域名（允许空串，非空须为合法 http/https 地址且不含 query/fragment）。
     *
     * @param publicBaseUrl 原始基础 URL
     */
    public void setPublicBaseUrl(String publicBaseUrl) {
        if (!StringUtils.hasText(publicBaseUrl)) {
            this.publicBaseUrl = "";
            return;
        }
        String trimmed = publicBaseUrl.trim();
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("ateng.solid.ext.mall.public-base-url 格式不合法: " + trimmed, ex);
        }
        String scheme = uri.getScheme();
        boolean validScheme = "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
        if (!validScheme || !StringUtils.hasText(uri.getHost())
                || StringUtils.hasText(uri.getRawQuery())
                || StringUtils.hasText(uri.getRawFragment())) {
            throw new IllegalArgumentException(
                    "ateng.solid.ext.mall.public-base-url 必须为合法的 http/https 基础 URL（不得含查询参数或片段）: " + trimmed
            );
        }
        this.publicBaseUrl = trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    /**
     * 设置并夹紧未支付订单超时分钟数至 {@code [5, 1440]}。
     *
     * @param orderExpireMinutes 原始分钟数
     */
    public void setOrderExpireMinutes(int orderExpireMinutes) {
        this.orderExpireMinutes = Math.min(1440, Math.max(5, orderExpireMinutes));
    }

    /**
     * 设置非生产秒级超时覆写值：负数与 0 归一化为 0（关闭），正数夹紧至 {@code [5, 3600]} 秒。
     *
     * @param orderExpireSecondsOverride 原始秒级覆写值
     */
    public void setOrderExpireSecondsOverride(int orderExpireSecondsOverride) {
        if (orderExpireSecondsOverride <= 0) {
            this.orderExpireSecondsOverride = 0;
            return;
        }
        this.orderExpireSecondsOverride = Math.min(
                MAX_ORDER_EXPIRE_SECONDS_OVERRIDE,
                Math.max(MIN_ORDER_EXPIRE_SECONDS_OVERRIDE, orderExpireSecondsOverride)
        );
    }

    /**
     * 计算订单支付超时截止时间：仅在非生产显式配置秒级覆写（&gt; 0）时按秒累加，否则沿用分钟配置。
     *
     * @param createdAt 下单基准时间
     * @return 过期截止时间
     */
    public LocalDateTime resolveOrderExpireTime(LocalDateTime createdAt) {
        if (orderExpireSecondsOverride > 0) {
            return createdAt.plusSeconds(orderExpireSecondsOverride);
        }
        return createdAt.plusMinutes(orderExpireMinutes);
    }

    /**
     * 设置并夹紧自动确认收货天数至 {@code [0, 90]}。
     *
     * @param autoReceiveDays 原始天数（0 表示关闭）
     */
    public void setAutoReceiveDays(int autoReceiveDays) {
        this.autoReceiveDays = Math.min(90, Math.max(0, autoReceiveDays));
    }

    /**
     * 设置并夹紧售后申请窗口天数至 {@code [0, 90]}。
     *
     * @param afterSaleWindowDays 原始天数（0 表示关闭）
     */
    public void setAfterSaleWindowDays(int afterSaleWindowDays) {
        this.afterSaleWindowDays = Math.min(90, Math.max(0, afterSaleWindowDays));
    }

    /**
     * 维护扫表调度器参数。
     */
    @Data
    public static class SchedulerProperties {

        /**
         * 是否激活定时扫表调度器
         */
        private boolean enabled = true;

        /**
         * 扫表固定延迟毫秒数（最小 5000ms）
         */
        private long fixedDelayMs = 60_000L;

        /**
         * 单轮无 COUNT 分批上限（范围 [1, 500]）
         */
        private int batchSize = 200;

        /**
         * REFUNDING 售后单触发主动查单同步的宽限秒数
         */
        private int refundSyncGraceSeconds = 120;

        public void setFixedDelayMs(long fixedDelayMs) {
            this.fixedDelayMs = Math.max(5_000L, fixedDelayMs);
        }

        public void setBatchSize(int batchSize) {
            this.batchSize = Math.min(500, Math.max(1, batchSize));
        }

        public void setRefundSyncGraceSeconds(int refundSyncGraceSeconds) {
            this.refundSyncGraceSeconds = Math.max(0, refundSyncGraceSeconds);
        }
    }

    /**
     * C 端交易与集合容量上限参数。
     */
    @Data
    public static class LimitsProperties {

        /**
         * 单会员购物车最大 SKU 种类数
         */
        private int maxCartItems = 50;

        /**
         * 单个 SKU 单次加购或直购数量上限
         */
        private int maxItemQty = 99;

        /**
         * 单会员收货地址上限
         */
        private int maxAddresses = 20;

        /**
         * 单张售后单最大私有凭证图片张数
         */
        private int maxAfterSaleEvidence = 6;

        /**
         * clientOrderToken 会员维度防重去重键 TTL 秒数
         */
        private int clientOrderTokenTtlSeconds = 300;
    }

    /**
     * 媒体上传安全守卫参数。
     */
    @Data
    public static class MediaProperties {

        /**
         * 商品素材与售后凭证单张图片大小上限（默认 5MB）
         */
        private long maxSizeBytes = DEFAULT_MEDIA_MAX_SIZE_BYTES;
    }
}
