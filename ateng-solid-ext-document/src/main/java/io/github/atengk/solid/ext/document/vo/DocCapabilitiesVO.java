package io.github.atengk.solid.ext.document.vo;

import io.github.atengk.solid.ext.document.enums.DocumentUploadMode;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 文档中心运行时能力与安全限额探测视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DocCapabilitiesVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 外置文档转换器（Gotenberg）是否已开启并可用
     */
    private boolean pdfConvertAvailable;

    /**
     * 异步批量任务中心是否可用
     */
    private boolean asyncBatchAvailable;

    /**
     * 大 PDF 上传裁决模式（AUTO / SERVER_PROXY）
     */
    private DocumentUploadMode uploadMode;

    /**
     * 文档模板最大允许上传字节数（默认 5MB）
     */
    private long maxTemplateBytes;

    /**
     * 视觉印章图片最大允许上传字节数（默认 2MB）
     */
    private long maxSealBytes;

    /**
     * 待治理 PDF 最大允许输入字节数（默认 20MB）
     */
    private long maxPdfInputBytes;

    /**
     * 单次同步 PDF 治理及页图渲染页数上限
     */
    private int maxPdfPages;

    /**
     * 文本水印允许的最大字符数
     */
    private int maxWatermarkTextLength;

    /**
     * 单页栅格定位图最大允许 DPI
     */
    private int previewImageMaxDpi;

    /**
     * 同步批量套打最大份数上限
     */
    private int syncBatchMaxCount;

    /**
     * 异步批量套打最大份数上限
     */
    private int asyncBatchMaxCount;

    /**
     * 试渲染临时产物保留小时数
     */
    private int trialRetentionHours;

    /**
     * 常规标准产物保留天数
     */
    private int standardRetentionDays;

    /**
     * 视觉印章非电子签名法定效力声明文案
     */
    private String visualSealDisclaimer;
}
