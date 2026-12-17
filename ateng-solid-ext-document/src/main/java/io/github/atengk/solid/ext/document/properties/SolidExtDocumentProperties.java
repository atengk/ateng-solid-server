package io.github.atengk.solid.ext.document.properties;

import io.github.atengk.solid.ext.document.enums.DocumentUploadMode;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * {@code ext-document} 文档中心强类型外部化配置属性（严禁使用 {@code @Value} 与 {@code @RefreshScope}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@ConfigurationProperties(prefix = "ateng.solid.ext.document")
public class SolidExtDocumentProperties {

    /**
     * 扩展总开关（默认关闭）
     */
    private boolean enabled = false;

    /**
     * 大 PDF 上传裁决策略（AUTO / SERVER_PROXY）
     */
    private DocumentUploadMode uploadMode = DocumentUploadMode.AUTO;

    /**
     * 模板 .docx / .pdf 上传上限（默认 5MB）
     */
    private long maxTemplateBytes = 5_242_880L;

    /**
     * 视觉印章 PNG / WEBP 上传上限（默认 2MB）
     */
    private long maxSealBytes = 2_097_152L;

    /**
     * 待治理 PDF 最大输入字节数（默认 20MB）
     */
    private long maxPdfInputBytes = 20_971_520L;

    /**
     * 单次同步 PDF 治理与栅格页图渲染上限页数（默认 50 页）
     */
    private int maxPdfPages = 50;

    /**
     * 文本水印最大字符数上限（防长文本撑爆绘制层）
     */
    private int maxWatermarkTextLength = 200;

    /**
     * 可选服务端运维级中文字体路径（严禁从请求参数透传）
     */
    private String watermarkFontPath = "";

    /**
     * 单页栅格定位图（previewImage）允许的最大 DPI 上限
     */
    private int previewImageMaxDpi = 150;

    /**
     * 同步批量套打最大份数上限
     */
    private int syncBatchMaxCount = 20;

    /**
     * 接入异步任务中心后的异步批量套打最大份数上限
     */
    private int asyncBatchMaxCount = 200;

    /**
     * TRIAL_TEMP 试渲染产物保留小时数
     */
    private int trialRetentionHours = 24;

    /**
     * STANDARD 常规产物保留天数
     */
    private int standardRetentionDays = 7;

    /**
     * 非 PERMANENT 归档台账物理清理天数（<= 0 永久保留）
     */
    private int recordRetentionDays = 180;

    /**
     * doc/tmp-input/ 临时大 PDF 前缀孤儿清理窗口
     */
    private Duration tmpInputOrphanTtl = Duration.ofHours(24);

    /**
     * 每日低峰正交清理 Cron（默认凌晨 03:55）
     */
    private String cleanupCron = "0 55 3 * * ?";

    /**
     * 清理单批最大扫描行数（<= 2000）
     */
    private int cleanupBatchSize = 1000;

    /**
     * 正式下载现签预签名链接有效期（秒，默认 5 分钟）
     */
    private int downloadUrlExpireSeconds = 300;

    /**
     * 外置可选 Gotenberg 文档转换配置
     */
    private GotenbergProperties gotenberg = new GotenbergProperties();

    /**
     * 外置 Gotenberg 转换服务子配置
     */
    @Data
    public static class GotenbergProperties {

        /**
         * 是否启用外置可选 Gotenberg（默认关闭）
         */
        private boolean enabled = false;

        /**
         * Gotenberg 服务基址（如 http://gotenberg:3000）
         */
        private String baseUrl = "";

        /**
         * 连接超时时长
         */
        private Duration connectTimeout = Duration.ofSeconds(5);

        /**
         * 转换读取超时时长（对齐网关 60s 路由超时）
         */
        private Duration readTimeout = Duration.ofSeconds(60);
    }
}
