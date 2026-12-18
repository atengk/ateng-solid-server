package io.github.atengk.solid.ext.document.engine;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.document.enums.CrossPageSealEdge;
import io.github.atengk.boot.document.enums.KeywordStampOccurrence;
import io.github.atengk.boot.document.enums.WatermarkLayer;
import io.github.atengk.boot.document.exception.DocumentException;
import io.github.atengk.boot.document.exception.DocumentResultCode;
import io.github.atengk.boot.document.pdf.PdfTemplate;
import io.github.atengk.boot.document.pdf.model.CrossPageSealOptions;
import io.github.atengk.boot.document.pdf.model.FormOptions;
import io.github.atengk.boot.document.pdf.model.ImageStampOptions;
import io.github.atengk.boot.document.pdf.model.KeywordStampOptions;
import io.github.atengk.boot.document.pdf.model.PdfRenderOptions;
import io.github.atengk.boot.document.pdf.model.RedactArea;
import io.github.atengk.boot.document.pdf.model.RedactOptions;
import io.github.atengk.boot.document.pdf.model.SecurityOptions;
import io.github.atengk.boot.document.pdf.model.TextPositionMatch;
import io.github.atengk.boot.document.pdf.model.WatermarkOptions;
import io.github.atengk.solid.common.spi.document.DocumentGovernanceSpec;
import io.github.atengk.solid.common.spi.document.DocumentRedactAreaSpec;
import io.github.atengk.solid.common.spi.document.DocumentRedactSpec;
import io.github.atengk.solid.common.spi.document.DocumentSealMatchMode;
import io.github.atengk.solid.common.spi.document.DocumentSealPositionMode;
import io.github.atengk.solid.common.spi.document.DocumentSealSpec;
import io.github.atengk.solid.common.spi.document.DocumentSecuritySpec;
import io.github.atengk.solid.common.spi.document.DocumentWatermarkLayer;
import io.github.atengk.solid.common.spi.document.DocumentWatermarkSpec;
import io.github.atengk.solid.ext.document.enums.ExtDocumentResultCode;
import io.github.atengk.solid.ext.document.properties.SolidExtDocumentProperties;
import io.github.atengk.solid.ext.document.service.DocSealService;
import io.github.atengk.solid.ext.document.support.DocumentContextSupport;
import io.github.atengk.solid.ext.document.support.DocumentSecurityGuard;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 固定 6 步安全拓扑顺序 PDF 治理、独立去密与单页栅格定位图渲染引擎（零 Servlet 与会话依赖）。
 * <p>
 * 强制不可逆执行顺序：源口令解开 → AcroForm 展平 → 物理涂黑与剥离元数据 → 视觉盖章 → 防泄密水印 → 256-AES 加密。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class PdfGovernancePipelineEngine {

    private final SolidExtDocumentProperties properties;
    private final DocumentSecurityGuard securityGuard;
    private final PdfTemplate pdfTemplate;
    private final DocSealService docSealService;

    /**
     * 构造 PDF 安全治理管道引擎。
     *
     * @param properties          扩展强类型配置属性
     * @param securityGuard       文件安全与魔数页数守卫
     * @param pdfTemplateProvider 可选注入底座 PDF 引擎
     * @param docSealService      视觉印章授权加载服务
     */
    public PdfGovernancePipelineEngine(
            SolidExtDocumentProperties properties,
            DocumentSecurityGuard securityGuard,
            ObjectProvider<PdfTemplate> pdfTemplateProvider,
            DocSealService docSealService
    ) {
        this.properties = properties;
        this.securityGuard = securityGuard;
        PdfTemplate available = pdfTemplateProvider != null ? pdfTemplateProvider.getIfAvailable() : null;
        this.pdfTemplate = available != null ? available : PdfTemplate.of();
        this.docSealService = docSealService;
    }

    /**
     * 按固定 6 步不可打乱安全拓扑顺序一次性编排执行 PDF 治理管道。
     *
     * @param sourcePdfBytes   源 PDF 字节数组
     * @param governance       治理配置（可空时仅校验并返回原规范字节与页数）
     * @param workTenantId     当前工作租户主键
     * @param operatorUserId   发起操作人用户主键
     * @param operatorUsername 发起操作人账号快照（非敏感水印宏）
     * @param operatorNickname 发起操作人昵称快照（非敏感水印宏）
     * @param traceId          全链路追踪号
     * @return 治理完成后的 PDF 字节数组与总页数
     */
    public GovernedPdfResult executeGovernancePipeline(
            byte[] sourcePdfBytes,
            DocumentGovernanceSpec governance,
            Long workTenantId,
            Long operatorUserId,
            String operatorUsername,
            String operatorNickname,
            String traceId
    ) {
        String sourcePassword = governance != null ? DocumentContextSupport.trimToNull(governance.sourcePassword()) : null;
        int pageCount = securityGuard.validateGovernancePdfBytes(sourcePdfBytes, sourcePassword);
        if (governance == null) {
            return new GovernedPdfResult(sourcePdfBytes, pageCount);
        }

        byte[] current = sourcePdfBytes;
        String fontPath = resolveWatermarkFontPath();

        // 1. 源口令解开（确保后续展平、涂黑、盖章与水印均在明文文档状态执行）
        if (isPdfEncryptedSafely(current)) {
            if (!StringUtils.hasText(sourcePassword)) {
                throw new BusinessException(ExtDocumentResultCode.DOC_PDF_PASSWORD_INCORRECT);
            }
            current = unprotectSafely(current, sourcePassword);
        }

        // 2. AcroForm 表单域展平固化（防接收方二次篡改表单字段值）
        if (Boolean.TRUE.equals(governance.flattenForms()) && hasAcroFormSafely(current)) {
            FormOptions formOptions = FormOptions.builder()
                    .flatten(true)
                    .customFontPath(fontPath)
                    .build();
            final byte[] flattenInput = current;
            current = invokePdfStep(
                    () -> pdfTemplate.fillFormToBytes(flattenInput, Collections.emptyMap(), formOptions),
                    "PDF AcroForm 表单展平失败"
            );
        }

        // 若同一流水线同时包含物理涂黑（会将命中页转为栅格图）与关键字盖章，须在涂黑前预先检索关键字物理坐标
        Map<Integer, List<TextPositionMatch>> preResolvedKeywordMatches =
                hasEffectiveRedaction(governance.redact()) && !CollectionUtils.isEmpty(governance.seals())
                        ? preResolveKeywordSealMatches(current, governance.seals(), pageCount)
                        : Collections.emptyMap();

        // 3. 物理涂黑脱敏与剥离 Info/XMP 元数据（必须在视觉盖章与水印前完成，避免覆损新压印元素）
        if (governance.redact() != null) {
            current = applyRedactionStep(current, governance.redact(), pageCount);
        }

        // 4. 视觉盖章（坐标 / 关键字忽略大小写 / 跨页骑缝，全量按受权 sealId 直读存储字节）
        if (!CollectionUtils.isEmpty(governance.seals())) {
            for (int i = 0; i < governance.seals().size(); i++) {
                DocumentSealSpec sealSpec = governance.seals().get(i);
                if (sealSpec == null) {
                    continue;
                }
                List<TextPositionMatch> preMatches = preResolvedKeywordMatches.get(i);
                current = applySealStep(current, sealSpec, pageCount, workTenantId, operatorUserId, preMatches);
            }
        }

        // 5. 防泄密物理水印（严格限长 200 字、仅注入非敏感会话宏与 YAML 运维字体路径）
        if (governance.watermark() != null) {
            current = applyWatermarkStep(
                    current,
                    governance.watermark(),
                    pageCount,
                    workTenantId,
                    operatorUserId,
                    operatorUsername,
                    operatorNickname,
                    traceId,
                    fontPath
            );
        }

        // 6. 256-AES 权限与口令加密封口（必须作为最终步骤执行）
        DocumentSecuritySpec security = governance.security();
        if (security != null
                && (StringUtils.hasText(security.ownerPassword()) || StringUtils.hasText(security.userPassword()))) {
            SecurityOptions secOptions = SecurityOptions.builder()
                    .ownerPassword(DocumentContextSupport.trimToNull(security.ownerPassword()))
                    .userPassword(DocumentContextSupport.trimToNull(security.userPassword()))
                    .canPrint(!Boolean.FALSE.equals(security.allowPrint()))
                    .canCopy(Boolean.TRUE.equals(security.allowCopy()))
                    .canModify(Boolean.TRUE.equals(security.allowModify()))
                    .canAnnotate(Boolean.TRUE.equals(security.allowModify()))
                    .canFillForms(Boolean.TRUE.equals(security.allowModify()))
                    .keyLength(256)
                    .build();
            final byte[] protectInput = current;
            current = invokePdfStep(
                    () -> pdfTemplate.protectToBytes(protectInput, secOptions),
                    "PDF 256-AES 加密保护失败"
            );
        }

        return new GovernedPdfResult(current, pageCount);
    }

    /**
     * 独立高危 PDF 去密：校验源口令并剥离文档加密与打印/复制权限限制。
     *
     * @param sourcePdfBytes 源 PDF 字节数组
     * @param sourcePassword 源文档打开或管理口令
     * @return 去密后明文 PDF 字节与总页数
     */
    public GovernedPdfResult decryptPdf(byte[] sourcePdfBytes, String sourcePassword) {
        String safePwd = DocumentContextSupport.trimToNull(sourcePassword);
        int pageCount = securityGuard.validateGovernancePdfBytes(sourcePdfBytes, safePwd);
        if (!isPdfEncryptedSafely(sourcePdfBytes)) {
            return new GovernedPdfResult(sourcePdfBytes, pageCount);
        }
        if (!StringUtils.hasText(safePwd)) {
            throw new BusinessException(ExtDocumentResultCode.DOC_PDF_PASSWORD_INCORRECT);
        }
        byte[] decrypted = unprotectSafely(sourcePdfBytes, safePwd);
        return new GovernedPdfResult(decrypted, pageCount);
    }

    /**
     * 渲染 PDF 指定页（1-based）为单页 PNG 栅格定位底图（DPI 硬夹紧不超过 {@code previewImageMaxDpi}）。
     *
     * @param pdfBytes       PDF 文档字节数组
     * @param pageNo         目标页码（1-based）
     * @param requestedDpi   请求 DPI（空或超过配置上限时自动夹紧）
     * @param sourcePassword 可选源口令
     * @return PNG 图片字节数组
     */
    public byte[] renderPagePng(byte[] pdfBytes, int pageNo, Float requestedDpi, String sourcePassword) {
        String safePwd = DocumentContextSupport.trimToNull(sourcePassword);
        int totalPages = securityGuard.validateGovernancePdfBytes(pdfBytes, safePwd);
        int maxPages = properties != null ? properties.getMaxPdfPages() : 50;
        int allowedMaxPage = maxPages > 0 ? Math.min(totalPages, maxPages) : totalPages;
        if (pageNo < 1 || pageNo > allowedMaxPage) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_PDF_PAGE_LIMIT_EXCEEDED,
                    "请求预览页码（" + pageNo + "）超出允许范围 1~" + allowedMaxPage
            );
        }
        int maxDpi = properties != null && properties.getPreviewImageMaxDpi() > 0
                ? properties.getPreviewImageMaxDpi()
                : 150;
        float effectiveDpi = requestedDpi != null && requestedDpi > 0f
                ? Math.min(requestedDpi, maxDpi)
                : maxDpi;
        PdfRenderOptions options = PdfRenderOptions.builder()
                .dpi(effectiveDpi)
                .format("png")
                .maxPages(allowedMaxPage)
                .password(safePwd)
                .build();
        return invokePdfStep(
                () -> pdfTemplate.renderPageToImageBytes(pdfBytes, pageNo - 1, options),
                "渲染 PDF 单页定位图失败"
        );
    }

    private byte[] applyRedactionStep(byte[] current, DocumentRedactSpec redact, int pageCount) {
        boolean hasKeywords = !CollectionUtils.isEmpty(redact.keywords())
                && redact.keywords().stream().anyMatch(StringUtils::hasText);
        boolean hasAreas = !CollectionUtils.isEmpty(redact.areas());
        boolean stripMetadata = !Boolean.FALSE.equals(redact.stripMetadata());

        if (!hasKeywords && !hasAreas) {
            if (stripMetadata) {
                return invokePdfStep(
                        () -> pdfTemplate.stripMetadataToBytes(current),
                        "剥离 PDF 元数据失败"
                );
            }
            return current;
        }

        List<String> cleanKeywords = hasKeywords
                ? redact.keywords().stream().filter(StringUtils::hasText).map(String::trim).toList()
                : Collections.emptyList();
        List<RedactArea> redactAreas = new ArrayList<>();
        if (hasAreas) {
            for (DocumentRedactAreaSpec area : redact.areas()) {
                if (area == null) {
                    continue;
                }
                int pageNo = area.pageNo() != null ? area.pageNo() : 0;
                assertValidPageNo(pageNo, pageCount);
                float w = area.width() != null ? area.width() : 0f;
                float h = area.height() != null ? area.height() : 0f;
                if (w <= 0f || h <= 0f) {
                    throw new BusinessException(CommonResultCode.BAD_REQUEST, "涂黑区域宽高必须大于 0");
                }
                redactAreas.add(RedactArea.builder()
                        .pageIndex(pageNo - 1)
                        .x(area.x() != null ? area.x() : 0f)
                        .y(area.y() != null ? area.y() : 0f)
                        .width(w)
                        .height(h)
                        .build());
            }
        }

        RedactOptions options = RedactOptions.builder()
                .keywords(cleanKeywords)
                .areas(redactAreas)
                .ignoreCase(Boolean.TRUE.equals(redact.ignoreCase()))
                .stripMetadata(stripMetadata)
                .maxPages(properties != null ? properties.getMaxPdfPages() : 50)
                .build();
        return invokePdfStep(
                () -> pdfTemplate.redactToBytes(current, options),
                "PDF 物理涂黑脱敏失败"
        );
    }

    private byte[] applySealStep(
            byte[] current,
            DocumentSealSpec spec,
            int pageCount,
            Long workTenantId,
            Long operatorUserId,
            List<TextPositionMatch> preResolvedKeywordMatches
    ) {
        DocSealService.AuthorizedSealAsset asset = docSealService.loadAuthorizedActiveSeal(
                spec.sealId(), workTenantId, operatorUserId
        );
        float widthPt = resolveDimension(spec.widthPt(), asset.seal().getDefaultWidthPt());
        float heightPt = resolveDimension(spec.heightPt(), asset.seal().getDefaultHeightPt());
        DocumentSealPositionMode mode = spec.positionMode() != null
                ? spec.positionMode()
                : DocumentSealPositionMode.COORDINATE;

        if (mode == DocumentSealPositionMode.COORDINATE) {
            int pageNo = spec.pageNo() != null ? spec.pageNo() : 1;
            assertValidPageNo(pageNo, pageCount);
            ImageStampOptions options = ImageStampOptions.builder()
                    .image(asset.imageBytes())
                    .pageIndex(pageNo - 1)
                    .x(spec.x() != null ? spec.x() : 0f)
                    .y(spec.y() != null ? spec.y() : 0f)
                    .width(widthPt)
                    .height(heightPt)
                    .opacity(1.0f)
                    .layer(WatermarkLayer.OVERLAY)
                    .build();
            return invokePdfStep(
                    () -> pdfTemplate.addImageStampToBytes(current, options),
                    "PDF 坐标视觉盖章失败"
            );
        }

        if (mode == DocumentSealPositionMode.KEYWORD) {
            if (!CollectionUtils.isEmpty(preResolvedKeywordMatches)) {
                float offsetX = spec.offsetX() != null ? spec.offsetX() : 0f;
                float offsetY = spec.offsetY() != null ? spec.offsetY() : 0f;
                byte[] output = current;
                for (TextPositionMatch match : preResolvedKeywordMatches) {
                    final byte[] stepInput = output;
                    ImageStampOptions options = ImageStampOptions.builder()
                            .image(asset.imageBytes())
                            .pageIndex(match.getPageIndex())
                            .x(match.getX() + offsetX)
                            .y(match.getY() + offsetY)
                            .width(widthPt)
                            .height(heightPt)
                            .opacity(1.0f)
                            .layer(WatermarkLayer.OVERLAY)
                            .build();
                    output = invokePdfStep(
                            () -> pdfTemplate.addImageStampToBytes(stepInput, options),
                            "PDF 关键字视觉盖章失败"
                    );
                }
                return output;
            }
            String keyword = DocumentContextSupport.trimToNull(spec.keyword());
            if (keyword == null) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "关键字盖章模式必须指定目标关键字");
            }
            KeywordStampOccurrence occurrence = mapOccurrence(spec.matchMode());
            Set<Integer> targetPages = normalizeTargetPages(spec.targetPages(), pageCount);
            KeywordStampOptions options = KeywordStampOptions.builder()
                    .keyword(keyword)
                    .stampImage(asset.imageBytes())
                    .width(widthPt)
                    .height(heightPt)
                    .offsetX(spec.offsetX() != null ? spec.offsetX() : 0f)
                    .offsetY(spec.offsetY() != null ? spec.offsetY() : 0f)
                    .opacity(1.0f)
                    .layer(WatermarkLayer.OVERLAY)
                    .occurrence(occurrence)
                    .targetPages(targetPages)
                    .ignoreCase(Boolean.TRUE.equals(spec.ignoreCase()))
                    .failIfNotFound(true)
                    .build();
            return invokePdfStep(
                    () -> pdfTemplate.stampAtKeywordToBytes(current, options),
                    "PDF 关键字视觉盖章失败"
            );
        }

        List<Integer> targetPagesList = !CollectionUtils.isEmpty(spec.targetPages())
                ? new ArrayList<>(normalizeTargetPages(spec.targetPages(), pageCount))
                : null;
        CrossPageSealOptions options = CrossPageSealOptions.builder()
                .sealImage(asset.imageBytes())
                .width(widthPt)
                .height(heightPt)
                .edge(CrossPageSealEdge.RIGHT)
                .targetPages(targetPagesList)
                .opacity(1.0f)
                .layer(WatermarkLayer.OVERLAY)
                .maxPages(properties != null ? properties.getMaxPdfPages() : 50)
                .build();
        return invokePdfStep(
                () -> pdfTemplate.stampCrossPageSealToBytes(current, options),
                "PDF 骑缝视觉盖章失败"
        );
    }

    private byte[] applyWatermarkStep(
            byte[] current,
            DocumentWatermarkSpec wm,
            int pageCount,
            Long workTenantId,
            Long operatorUserId,
            String operatorUsername,
            String operatorNickname,
            String traceId,
            String fontPath
    ) {
        WatermarkLayer layer = wm.layer() == DocumentWatermarkLayer.UNDERLAY
                ? WatermarkLayer.UNDERLAY
                : WatermarkLayer.OVERLAY;
        float opacity = wm.opacity() != null ? Math.min(1.0f, Math.max(0.05f, wm.opacity())) : 0.2f;
        float rotation = wm.rotation() != null ? wm.rotation() : -30f;
        float fontSize = wm.fontSize() != null ? wm.fontSize() : 24f;
        String colorHex = StringUtils.hasText(wm.colorHex()) ? wm.colorHex().trim() : "#64748B";
        Set<Integer> effectiveTargetPages = resolveWatermarkTargetPages(wm.targetPages(), wm.skipPages(), pageCount);

        byte[] output = current;
        String text = DocumentContextSupport.trimToNull(wm.text());
        if (text != null) {
            int maxLen = properties != null && properties.getMaxWatermarkTextLength() > 0
                    ? properties.getMaxWatermarkTextLength()
                    : 200;
            if (text.length() > maxLen) {
                throw new BusinessException(
                        CommonResultCode.BAD_REQUEST,
                        "防泄密水印文本长度超出允许上限（" + maxLen + " 字符）"
                );
            }
            Map<String, Object> macroVars = new LinkedHashMap<>();
            Map<String, Object> userVars = new LinkedHashMap<>();
            userVars.put("username", operatorUsername != null ? operatorUsername : "SYSTEM");
            userVars.put("nickname", operatorNickname != null ? operatorNickname : (operatorUsername != null ? operatorUsername : "SYSTEM"));
            macroVars.put("user", userVars);
            macroVars.put("tenantId", workTenantId != null ? workTenantId : 0L);
            macroVars.put("traceId", traceId != null ? traceId : "");

            WatermarkOptions textOptions = WatermarkOptions.builder()
                    .text(text)
                    .layer(layer)
                    .opacity(opacity)
                    .rotation(rotation)
                    .fontSize(fontSize)
                    .color(colorHex)
                    .targetPages(effectiveTargetPages)
                    .variables(macroVars)
                    .customFontPath(fontPath)
                    .maxPages(properties != null ? properties.getMaxPdfPages() : 50)
                    .build();
            byte[] stepInput = output;
            output = invokePdfStep(
                    () -> pdfTemplate.addWatermarkToBytes(stepInput, textOptions),
                    "PDF 防泄密文本水印叠加失败"
            );
        }

        if (wm.imageSealId() != null) {
            DocSealService.AuthorizedSealAsset sealAsset = docSealService.loadAuthorizedActiveSeal(
                    wm.imageSealId(), workTenantId, operatorUserId
            );
            WatermarkOptions imgOptions = WatermarkOptions.builder()
                    .image(sealAsset.imageBytes())
                    .layer(layer)
                    .opacity(opacity)
                    .rotation(rotation)
                    .targetPages(effectiveTargetPages)
                    .maxPages(properties != null ? properties.getMaxPdfPages() : 50)
                    .build();
            byte[] stepInput = output;
            output = invokePdfStep(
                    () -> pdfTemplate.addImageWatermarkToBytes(stepInput, sealAsset.imageBytes(), imgOptions),
                    "PDF 图片平铺水印叠加失败"
            );
        }
        return output;
    }

    private boolean isPdfEncryptedSafely(byte[] pdfBytes) {
        try {
            return pdfTemplate.isEncrypted(pdfBytes);
        } catch (DocumentException ex) {
            if (Objects.equals(ex.getCode(), DocumentResultCode.PASSWORD_ERROR.getCode())) {
                return true;
            }
            throw new BusinessException(ExtDocumentResultCode.DOC_PDF_FILE_INVALID, "读取 PDF 加密状态失败", ex);
        }
    }

    private boolean hasAcroFormSafely(byte[] pdfBytes) {
        try {
            return pdfTemplate.hasAcroForm(pdfBytes);
        } catch (Exception ex) {
            return false;
        }
    }

    private byte[] unprotectSafely(byte[] pdfBytes, String sourcePassword) {
        try {
            return pdfTemplate.unprotectToBytes(pdfBytes, sourcePassword);
        } catch (DocumentException ex) {
            if (Objects.equals(ex.getCode(), DocumentResultCode.PASSWORD_ERROR.getCode())) {
                throw new BusinessException(ExtDocumentResultCode.DOC_PDF_PASSWORD_INCORRECT, ex);
            }
            throw new BusinessException(ExtDocumentResultCode.DOC_PDF_FILE_INVALID, "解开 PDF 口令失败", ex);
        }
    }

    private byte[] invokePdfStep(PdfAction action, String errorMessage) {
        try {
            return action.execute();
        } catch (BusinessException ex) {
            if (Objects.equals(ex.getCode(), DocumentResultCode.KEYWORD_NOT_FOUND.getCode())) {
                throw new BusinessException(ExtDocumentResultCode.DOC_PDF_KEYWORD_NOT_FOUND, ex);
            }
            if (Objects.equals(ex.getCode(), DocumentResultCode.PASSWORD_ERROR.getCode())) {
                throw new BusinessException(ExtDocumentResultCode.DOC_PDF_PASSWORD_INCORRECT, ex);
            }
            if (Objects.equals(ex.getCode(), DocumentResultCode.PDF_PAGE_INDEX_OUT_OF_BOUNDS.getCode())
                    || Objects.equals(ex.getCode(), DocumentResultCode.PDF_RENDER_EXCEEDED_MAX_PAGES.getCode())) {
                throw new BusinessException(ExtDocumentResultCode.DOC_PDF_PAGE_LIMIT_EXCEEDED, ex);
            }
            if (Objects.equals(ex.getCode(), ExtDocumentResultCode.DOC_SEAL_NOT_FOUND.getCode())
                    || Objects.equals(ex.getCode(), ExtDocumentResultCode.DOC_SEAL_DISABLED.getCode())
                    || Objects.equals(ex.getCode(), ExtDocumentResultCode.DOC_SEAL_FORBIDDEN.getCode())
                    || Objects.equals(ex.getCode(), ExtDocumentResultCode.DOC_PDF_KEYWORD_NOT_FOUND.getCode())
                    || Objects.equals(ex.getCode(), ExtDocumentResultCode.DOC_PDF_PAGE_LIMIT_EXCEEDED.getCode())
                    || Objects.equals(ex.getCode(), ExtDocumentResultCode.DOC_PDF_PASSWORD_INCORRECT.getCode())) {
                throw ex;
            }
            throw new BusinessException(ExtDocumentResultCode.DOC_PDF_FILE_INVALID, errorMessage, ex);
        } catch (Exception ex) {
            throw new BusinessException(ExtDocumentResultCode.DOC_PDF_FILE_INVALID, errorMessage, ex);
        }
    }

    private String resolveWatermarkFontPath() {
        if (properties == null || !StringUtils.hasText(properties.getWatermarkFontPath())) {
            return null;
        }
        return properties.getWatermarkFontPath().trim();
    }

    private static float resolveDimension(Float requested, BigDecimal fallback) {
        if (requested != null && requested > 0f) {
            return requested;
        }
        return fallback != null && fallback.compareTo(BigDecimal.ZERO) > 0 ? fallback.floatValue() : 119f;
    }

    private static boolean hasEffectiveRedaction(DocumentRedactSpec redact) {
        if (redact == null) {
            return false;
        }
        boolean hasKeywords = !CollectionUtils.isEmpty(redact.keywords())
                && redact.keywords().stream().anyMatch(StringUtils::hasText);
        return hasKeywords || !CollectionUtils.isEmpty(redact.areas());
    }

    private Map<Integer, List<TextPositionMatch>> preResolveKeywordSealMatches(
            byte[] plainPdfBytes,
            List<DocumentSealSpec> seals,
            int pageCount
    ) {
        Map<Integer, List<TextPositionMatch>> resolved = new LinkedHashMap<>();
        for (int i = 0; i < seals.size(); i++) {
            DocumentSealSpec spec = seals.get(i);
            if (spec == null || spec.positionMode() != DocumentSealPositionMode.KEYWORD) {
                continue;
            }
            String keyword = DocumentContextSupport.trimToNull(spec.keyword());
            if (keyword == null) {
                throw new BusinessException(CommonResultCode.BAD_REQUEST, "关键字盖章模式必须指定目标关键字");
            }
            Set<Integer> targetPages = normalizeTargetPages(spec.targetPages(), pageCount);
            List<TextPositionMatch> allMatches;
            try {
                allMatches = pdfTemplate.findTextPositions(plainPdfBytes, keyword);
            } catch (Exception ex) {
                throw new BusinessException(ExtDocumentResultCode.DOC_PDF_FILE_INVALID, "检索 PDF 盖章关键字坐标失败", ex);
            }
            List<TextPositionMatch> filtered = new ArrayList<>();
            if (allMatches != null) {
                for (TextPositionMatch match : allMatches) {
                    if (match == null) {
                        continue;
                    }
                    int pageNo = match.getPageIndex() + 1;
                    if (targetPages == null || targetPages.contains(pageNo)) {
                        filtered.add(match);
                    }
                }
            }
            if (filtered.isEmpty()) {
                throw new BusinessException(ExtDocumentResultCode.DOC_PDF_KEYWORD_NOT_FOUND);
            }
            KeywordStampOccurrence occurrence = mapOccurrence(spec.matchMode());
            List<TextPositionMatch> selected = switch (occurrence) {
                case FIRST -> List.of(filtered.getFirst());
                case LAST -> List.of(filtered.getLast());
                case ALL -> List.copyOf(filtered);
            };
            resolved.put(i, selected);
        }
        return resolved;
    }

    private static KeywordStampOccurrence mapOccurrence(DocumentSealMatchMode mode) {
        if (mode == null) {
            return KeywordStampOccurrence.LAST;
        }
        return switch (mode) {
            case FIRST -> KeywordStampOccurrence.FIRST;
            case LAST -> KeywordStampOccurrence.LAST;
            case ALL -> KeywordStampOccurrence.ALL;
        };
    }

    private static void assertValidPageNo(int pageNo, int pageCount) {
        if (pageNo < 1 || pageNo > pageCount) {
            throw new BusinessException(
                    ExtDocumentResultCode.DOC_PDF_PAGE_LIMIT_EXCEEDED,
                    "目标页码（" + pageNo + "）超出文档页数范围 1~" + pageCount
            );
        }
    }

    private static Set<Integer> normalizeTargetPages(List<Integer> rawPages, int pageCount) {
        if (CollectionUtils.isEmpty(rawPages)) {
            return null;
        }
        Set<Integer> normalized = new LinkedHashSet<>();
        for (Integer p : rawPages) {
            if (p != null) {
                assertValidPageNo(p, pageCount);
                normalized.add(p);
            }
        }
        return normalized.isEmpty() ? null : normalized;
    }

    private static Set<Integer> resolveWatermarkTargetPages(
            List<Integer> targetPages,
            List<Integer> skipPages,
            int pageCount
    ) {
        boolean hasTargets = !CollectionUtils.isEmpty(targetPages);
        boolean hasSkips = !CollectionUtils.isEmpty(skipPages);
        if (!hasTargets && !hasSkips) {
            return null;
        }
        Set<Integer> candidates = new LinkedHashSet<>();
        if (hasTargets) {
            for (Integer p : targetPages) {
                if (p != null && p >= 1 && p <= pageCount) {
                    candidates.add(p);
                }
            }
        } else {
            for (int p = 1; p <= pageCount; p++) {
                candidates.add(p);
            }
        }
        if (hasSkips) {
            for (Integer s : skipPages) {
                if (s != null) {
                    candidates.remove(s);
                }
            }
        }
        return candidates;
    }

    @FunctionalInterface
    private interface PdfAction {
        byte[] execute();
    }

    /**
     * 治理或去密后的 PDF 输出结果载体。
     *
     * @param pdfBytes  治理完成的 PDF 字节数组
     * @param pageCount 文档总页数
     */
    public record GovernedPdfResult(byte[] pdfBytes, int pageCount) {
    }
}
