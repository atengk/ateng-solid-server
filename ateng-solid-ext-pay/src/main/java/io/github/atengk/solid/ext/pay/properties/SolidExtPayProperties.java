package io.github.atengk.solid.ext.pay.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;

/**
 * {@code ext-pay} 统一商业支付中心强类型配置属性（前缀 {@code ateng.solid.ext.pay}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@ConfigurationProperties(prefix = "ateng.solid.ext.pay")
public class SolidExtPayProperties {

    /**
     * 扩展总开关（默认关闭）
     */
    private boolean enabled = false;

    /**
     * 生产环境是否允许启用或触发 MOCK 模拟支付通道（prod 环境强制为 false）
     */
    private boolean allowMockInProd = false;

    /**
     * 对外异步回调基址（无尾斜杠、禁带查询串或锚点；prod 必填合法非回环 https:// 基址）
     */
    private String publicNotifyBaseUrl = "http://localhost:28100";

    /**
     * 默认订单有效期（分钟，允许范围 5 ~ 1440）
     */
    private int defaultExpireMinutes = 30;

    /**
     * 公开异步回调入站最大字节数（默认 256KB）
     */
    private int maxNotifyBodyBytes = 262_144;

    /**
     * MOCK 回调时间戳防重放窗口（秒，默认 ±300s）
     */
    private long notifyTimestampWindowSeconds = 300L;

    /**
     * 是否启用超时未支付订单扫单关单调度
     */
    private boolean expireScanEnabled = true;

    /**
     * 超时未支付订单扫单 Cron（默认每 5 分钟）
     */
    private String expireScanCron = "0 */5 * * * ?";

    /**
     * 单次超时扫单最大处理条数（上限 500）
     */
    private int expireScanBatchSize = 200;

    /**
     * 是否启用每日自动 T-1 对账调度
     */
    private boolean reconcileEnabled = true;

    /**
     * 每日 T-1 对账 Cron（默认凌晨 02:30）
     */
    private String reconcileCron = "0 30 2 * * ?";

    /**
     * 人工上传离线对账单文件大小上限（字节，默认 20MB）
     */
    private long maxReconcileUploadBytes = 20_971_520L;

    /**
     * 异步通知日志保留天数（<= 0 表示永久保留）
     */
    private int notifyLogRetentionDays = 90;

    /**
     * 异步通知日志分批清理 Cron（默认凌晨 04:05）
     */
    private String notifyLogCleanupCron = "0 5 4 * * ?";

    /**
     * 异步通知日志单批清理上限（上限 2000）
     */
    private int notifyLogCleanupBatchSize = 1000;

    /**
     * 管理台沙箱收银测试针对真实微信/支付宝渠道的单笔金额硬限额（元）
     */
    private BigDecimal sandboxRealChannelMaxAmount = new BigDecimal("1.00");
}
