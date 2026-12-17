package io.github.atengk.solid.ext.document.service;

import io.github.atengk.boot.document.spi.DocumentConverter;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskSubmitter;
import io.github.atengk.solid.ext.document.properties.SolidExtDocumentProperties;
import io.github.atengk.solid.ext.document.support.DocumentContextSupport;
import io.github.atengk.solid.ext.document.vo.DocCapabilitiesVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;

/**
 * 文档中心运行时能力与安全限额探测服务。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class DocCapabilityService {

    private final SolidExtDocumentProperties properties;
    private final ObjectProvider<DocumentConverter> documentConverterProvider;
    private final ObjectProvider<SolidAsyncTaskSubmitter> asyncTaskSubmitterProvider;

    /**
     * 读取文档中心当前转换器可用性、异步批量开关、文件限额与视觉印章合规声明。
     *
     * @return 运行时能力视图
     */
    public DocCapabilitiesVO getCapabilities() {
        DocumentConverter converter = documentConverterProvider != null
                ? documentConverterProvider.getIfAvailable()
                : null;
        boolean gotenbergEnabled = properties.getGotenberg() != null && properties.getGotenberg().isEnabled();
        boolean pdfConvertAvailable = gotenbergEnabled && converter != null && converter.isAvailable();

        SolidAsyncTaskSubmitter submitter = asyncTaskSubmitterProvider != null
                ? asyncTaskSubmitterProvider.getIfAvailable()
                : null;
        boolean asyncBatchAvailable = submitter != null && submitter.isAvailable();

        return DocCapabilitiesVO.builder()
                .pdfConvertAvailable(pdfConvertAvailable)
                .asyncBatchAvailable(asyncBatchAvailable)
                .uploadMode(properties.getUploadMode())
                .maxTemplateBytes(properties.getMaxTemplateBytes())
                .maxSealBytes(properties.getMaxSealBytes())
                .maxPdfInputBytes(properties.getMaxPdfInputBytes())
                .maxPdfPages(properties.getMaxPdfPages())
                .maxWatermarkTextLength(properties.getMaxWatermarkTextLength())
                .previewImageMaxDpi(properties.getPreviewImageMaxDpi())
                .syncBatchMaxCount(properties.getSyncBatchMaxCount())
                .asyncBatchMaxCount(properties.getAsyncBatchMaxCount())
                .trialRetentionHours(properties.getTrialRetentionHours())
                .standardRetentionDays(properties.getStandardRetentionDays())
                .visualSealDisclaimer(DocumentContextSupport.VISUAL_SEAL_DISCLAIMER)
                .build();
    }
}
