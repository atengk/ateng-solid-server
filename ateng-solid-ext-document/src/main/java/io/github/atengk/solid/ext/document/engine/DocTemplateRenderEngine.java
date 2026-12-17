package io.github.atengk.solid.ext.document.engine;

import com.deepoove.poi.config.ConfigureBuilder;
import com.deepoove.poi.data.PictureRenderData;
import com.deepoove.poi.data.PictureType;
import com.deepoove.poi.data.Pictures;
import com.deepoove.poi.plugin.table.LoopColumnTableRenderPolicy;
import com.deepoove.poi.plugin.table.LoopRowTableRenderPolicy;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.document.pdf.PdfTemplate;
import io.github.atengk.boot.document.pdf.model.FormOptions;
import io.github.atengk.boot.document.spi.DocumentConverter;
import io.github.atengk.boot.document.word.WordTemplate;
import io.github.atengk.boot.document.word.model.FloatingPicture;
import io.github.atengk.boot.document.word.policy.FloatingPictureRenderPolicy;
import io.github.atengk.solid.ext.document.enums.DocumentFieldRenderKind;
import io.github.atengk.solid.ext.document.enums.ExtDocumentResultCode;
import io.github.atengk.solid.ext.document.model.DocTemplateFieldSchema;
import io.github.atengk.solid.ext.document.properties.SolidExtDocumentProperties;
import io.github.atengk.solid.ext.document.service.DocSealService;
import io.github.atengk.solid.ext.document.support.DocumentFieldSchemaSupport;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.io.ByteArrayInputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 文档模板安全套打渲染与 Gotenberg 一步转 PDF 引擎（永久禁用 {@code SpringEL}，严禁外部图片 URL 防 SSRF）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class DocTemplateRenderEngine {

    private final SolidExtDocumentProperties properties;
    private final DocumentFieldSchemaSupport fieldSchemaSupport;
    private final DocSealService docSealService;
    private final PdfTemplate pdfTemplate;
    private final ObjectProvider<DocumentConverter> documentConverterProvider;

    /**
     * 构造文档模板渲染与转换引擎。
     *
     * @param properties                扩展强类型配置
     * @param fieldSchemaSupport        安全 Word 引擎与 Schema 编解码器
     * @param docSealService            视觉印章授权加载服务
     * @param pdfTemplateProvider       可选注入底座 PDF 引擎
     * @param documentConverterProvider 可选注入 Gotenberg 文档转换器
     */
    public DocTemplateRenderEngine(
            SolidExtDocumentProperties properties,
            DocumentFieldSchemaSupport fieldSchemaSupport,
            DocSealService docSealService,
            ObjectProvider<PdfTemplate> pdfTemplateProvider,
            ObjectProvider<DocumentConverter> documentConverterProvider
    ) {
        this.properties = properties;
        this.fieldSchemaSupport = fieldSchemaSupport;
        this.docSealService = docSealService;
        PdfTemplate availablePdf = pdfTemplateProvider != null ? pdfTemplateProvider.getIfAvailable() : null;
        this.pdfTemplate = availablePdf != null ? availablePdf : PdfTemplate.of();
        this.documentConverterProvider = documentConverterProvider;
    }

    /**
     * 判断当前运行时外置 Gotenberg 文档转换器是否启用且可用。
     *
     * @return 可用返回 {@code true}
     */
    public boolean isPdfConvertAvailable() {
        boolean enabled = properties != null
                && properties.getGotenberg() != null
                && properties.getGotenberg().isEnabled();
        if (!enabled) {
            return false;
        }
        DocumentConverter converter = documentConverterProvider != null
                ? documentConverterProvider.getIfAvailable()
                : null;
        return converter != null && converter.isAvailable();
    }

    /**
     * 渲染 Word（{@code .docx}）模板（按字段元数据动态绑定非预设表格循环/浮动印章策略，永久关闭 SpringEL）。
     *
     * @param templateBytes  源 {@code .docx} 模板字节数组
     * @param schema         结构化变量元数据清单
     * @param variables      业务渲染变量映射
     * @param sealBindings   印章变量名到受权印章 ID 的映射
     * @param workTenantId   当前工作租户主键
     * @param operatorUserId 当前操作人用户主键
     * @return 渲染生成的 {@code .docx} 字节数组
     */
    public byte[] renderWordDocx(
            byte[] templateBytes,
            List<DocTemplateFieldSchema> schema,
            Map<String, Object> variables,
            Map<String, Long> sealBindings,
            Long workTenantId,
            Long operatorUserId
    ) {
        WordTemplate wordTemplate = fieldSchemaSupport.getWordTemplate();
        // 严禁调用 useSpringEL；仅通过结构化 renderKind 动态绑定循环与浮动印章渲染策略
        ConfigureBuilder builder = wordTemplate.configureBuilder(false);
        Map<String, Object> renderModel = new LinkedHashMap<>();
        if (!CollectionUtils.isEmpty(variables)) {
            renderModel.putAll(variables);
        }

        if (!CollectionUtils.isEmpty(schema)) {
            for (DocTemplateFieldSchema field : schema) {
                if (field == null || !StringUtils.hasText(field.getName())) {
                    continue;
                }
                String name = field.getName().trim();
                DocumentFieldRenderKind kind = field.getRenderKind() != null
                        ? field.getRenderKind()
                        : DocumentFieldRenderKind.TEXT;

                if (kind == DocumentFieldRenderKind.LOOP_ROW) {
                    builder.bind(name, new LoopRowTableRenderPolicy(true));
                } else if (kind == DocumentFieldRenderKind.LOOP_COLUMN) {
                    builder.bind(name, new LoopColumnTableRenderPolicy(true));
                } else if (kind == DocumentFieldRenderKind.FLOATING_SEAL) {
                    builder.bind(name, new FloatingPictureRenderPolicy());
                    bindAuthorizedSealImage(name, true, renderModel, sealBindings, workTenantId, operatorUserId);
                } else if (kind == DocumentFieldRenderKind.IMAGE) {
                    bindAuthorizedSealImage(name, false, renderModel, sealBindings, workTenantId, operatorUserId);
                } else if (!renderModel.containsKey(name) && StringUtils.hasText(field.getDefaultValue())) {
                    renderModel.put(name, field.getDefaultValue());
                }
            }
        }

        // 即使字段未在 Schema 中显式标注为 IMAGE/FLOATING_SEAL，也防御性处理显式传入的 sealBindings
        if (!CollectionUtils.isEmpty(sealBindings)) {
            for (Map.Entry<String, Long> entry : sealBindings.entrySet()) {
                String key = entry.getKey();
                if (!StringUtils.hasText(key) || renderModel.get(key) instanceof PictureRenderData
                        || renderModel.get(key) instanceof FloatingPicture) {
                    continue;
                }
                if (entry.getValue() != null) {
                    DocSealService.AuthorizedSealAsset asset = docSealService.loadAuthorizedActiveSeal(
                            entry.getValue(), workTenantId, operatorUserId
                    );
                    renderModel.put(key, buildPictureData(asset));
                }
            }
        }

        try {
            return wordTemplate.renderToBytes(new ByteArrayInputStream(templateBytes), renderModel, builder.build());
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_TEMPLATE_FILE_INVALID, "Word 模板套打渲染失败", ex);
        }
    }

    /**
     * 填充并默认展平 AcroForm 表单 PDF 模板（依托底座自动开启 CJK 中文字体子集嵌入）。
     *
     * @param templateBytes 源 PDF 表单字节数组
     * @param variables     表单域键值对
     * @return 填充并展平后的 PDF 字节数组
     */
    public byte[] renderPdfForm(byte[] templateBytes, Map<String, Object> variables) {
        Map<String, Object> safeVars = !CollectionUtils.isEmpty(variables) ? variables : Collections.emptyMap();
        String fontPath = properties != null && StringUtils.hasText(properties.getWatermarkFontPath())
                ? properties.getWatermarkFontPath().trim()
                : null;
        FormOptions options = FormOptions.builder()
                .flatten(true)
                .customFontPath(fontPath)
                .build();
        try {
            return pdfTemplate.fillFormToBytes(templateBytes, safeVars, options);
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_PDF_FILE_INVALID, "PDF 表单模板填充展平失败", ex);
        }
    }

    /**
     * 调用外置 Gotenberg 将 {@code .docx} 转换为 PDF（校验开关可用性、响应体积上限及 {@code %PDF-} 魔数）。
     *
     * @param docxBytes 源 {@code .docx} 字节数组
     * @return 转换输出的 PDF 字节数组
     */
    public byte[] convertDocxToPdf(byte[] docxBytes) {
        if (!isPdfConvertAvailable()) {
            throw new BusinessException(ExtDocumentResultCode.DOC_PDF_CONVERT_UNAVAILABLE);
        }
        DocumentConverter converter = documentConverterProvider.getIfAvailable();
        if (converter == null) {
            throw new BusinessException(ExtDocumentResultCode.DOC_PDF_CONVERT_UNAVAILABLE);
        }
        byte[] pdfBytes;
        try {
            pdfBytes = converter.docxToPdf(new ByteArrayInputStream(docxBytes));
        } catch (Exception ex) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_PDF_CONVERT_UNAVAILABLE,
                    "外置文档转换服务（Gotenberg）调用失败或触发安全拒止",
                    ex
            );
        }
        long maxBytes = properties != null ? properties.getMaxPdfInputBytes() : 20_971_520L;
        if (pdfBytes == null || pdfBytes.length == 0 || pdfBytes.length > maxBytes || !startsWithPdfMagic(pdfBytes)) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_PDF_CONVERT_UNAVAILABLE,
                    "文档转换服务返回内容为空、格式非 PDF 或超出体积上限"
            );
        }
        return pdfBytes;
    }

    private void bindAuthorizedSealImage(
            String fieldName,
            boolean floating,
            Map<String, Object> renderModel,
            Map<String, Long> sealBindings,
            Long workTenantId,
            Long operatorUserId
    ) {
        Long sealId = sealBindings != null ? sealBindings.get(fieldName) : null;
        Object rawValue = renderModel.get(fieldName);
        if (rawValue instanceof String strVal) {
            String lower = strVal.trim().toLowerCase(Locale.ROOT);
            if (lower.startsWith("http://") || lower.startsWith("https://")) {
                throw new BusinessException(
                        ExtDocumentResultCode.DOC_TEMPLATE_SCHEMA_INVALID,
                        "字段 " + fieldName + " 禁止传入外部 HTTP/HTTPS URL，仅允许传入受权印章 sealId"
                );
            }
            if (sealId == null && StringUtils.hasText(strVal)) {
                sealId = tryParsePositiveLong(strVal.trim());
                if (sealId == null) {
                    throw new BusinessException(
                            ExtDocumentResultCode.DOC_TEMPLATE_SCHEMA_INVALID,
                            "图片/印章字段 " + fieldName + " 必须提供合法数字 sealId"
                    );
                }
            }
        } else if (sealId == null && rawValue instanceof Number number) {
            long parsed = number.longValue();
            if (parsed > 0L) {
                sealId = parsed;
            }
        }

        if (sealId == null) {
            renderModel.remove(fieldName);
            return;
        }
        DocSealService.AuthorizedSealAsset asset = docSealService.loadAuthorizedActiveSeal(
                sealId, workTenantId, operatorUserId
        );
        PictureRenderData pic = buildPictureData(asset);
        renderModel.put(fieldName, floating ? FloatingPicture.of(pic) : pic);
    }

    private static PictureRenderData buildPictureData(DocSealService.AuthorizedSealAsset asset) {
        int widthPx = asset.seal().getDefaultWidthPt() != null
                ? Math.max(24, Math.round(asset.seal().getDefaultWidthPt().floatValue() * 1.33f))
                : 158;
        int heightPx = asset.seal().getDefaultHeightPt() != null
                ? Math.max(24, Math.round(asset.seal().getDefaultHeightPt().floatValue() * 1.33f))
                : 158;
        return Pictures.ofBytes(asset.imageBytes(), PictureType.PNG)
                .size(widthPx, heightPx)
                .create();
    }

    private static Long tryParsePositiveLong(String raw) {
        try {
            long parsed = Long.parseLong(raw);
            return parsed > 0L ? parsed : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static boolean startsWithPdfMagic(byte[] bytes) {
        return bytes.length >= 5
                && bytes[0] == '%'
                && bytes[1] == 'P'
                && bytes[2] == 'D'
                && bytes[3] == 'F'
                && bytes[4] == '-';
    }
}
