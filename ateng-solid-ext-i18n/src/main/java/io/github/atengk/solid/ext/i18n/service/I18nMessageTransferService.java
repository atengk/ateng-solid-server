package io.github.atengk.solid.ext.i18n.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.excel.enums.HeaderValidationStrategy;
import io.github.atengk.boot.excel.model.ExcelErrorRow;
import io.github.atengk.boot.excel.model.ExcelReadResult;
import io.github.atengk.boot.excel.model.ExcelRowData;
import io.github.atengk.boot.excel.util.ExcelFeedbackUtil;
import io.github.atengk.boot.excel.util.ExcelUtil;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.ext.i18n.codec.I18nJsonCodec;
import io.github.atengk.solid.ext.i18n.codec.I18nJsonCodec.JsonFlattenResult;
import io.github.atengk.solid.ext.i18n.entity.ExtI18nLanguage;
import io.github.atengk.solid.ext.i18n.entity.ExtI18nMessage;
import io.github.atengk.solid.ext.i18n.enums.ExtI18nResultCode;
import io.github.atengk.solid.ext.i18n.enums.I18nExcelExportMode;
import io.github.atengk.solid.ext.i18n.enums.I18nExportScope;
import io.github.atengk.solid.ext.i18n.enums.I18nImportConflictStrategy;
import io.github.atengk.solid.ext.i18n.enums.I18nJsonExportFormat;
import io.github.atengk.solid.ext.i18n.enums.I18nMessageCategory;
import io.github.atengk.solid.ext.i18n.excel.I18nMessageExcelRow;
import io.github.atengk.solid.ext.i18n.mapper.ExtI18nLanguageMapper;
import io.github.atengk.solid.ext.i18n.mapper.ExtI18nMessageMapper;
import io.github.atengk.solid.ext.i18n.request.I18nMessageExportQuery;
import io.github.atengk.solid.ext.i18n.runtime.properties.SolidExtI18nProperties;
import io.github.atengk.solid.ext.i18n.service.I18nMessageBatchPersistHelper.PersistStats;
import io.github.atengk.solid.ext.i18n.service.I18nMessageBatchPersistHelper.PreparedMessageRow;
import io.github.atengk.solid.ext.i18n.support.I18nImportFeedbackStore;
import io.github.atengk.solid.ext.i18n.support.I18nImportFeedbackStore.FeedbackFile;
import io.github.atengk.solid.ext.i18n.support.I18nLocaleSupport;
import io.github.atengk.solid.ext.i18n.support.I18nMessageKeyValidator;
import io.github.atengk.solid.ext.i18n.support.I18nMessageKeyValidator.ValidationDiagnostic;
import io.github.atengk.solid.ext.i18n.support.I18nOperatorContext;
import io.github.atengk.solid.ext.i18n.vo.I18nImportErrorVO;
import io.github.atengk.solid.ext.i18n.vo.I18nImportResultVO;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 动态多语言词条 JSON 与 Excel 整批原子导入导出协调服务（零 {@code jakarta.servlet} 依赖）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class I18nMessageTransferService {

    private static final long DEFAULT_MAX_EXCEL_BYTES = 5_242_880L;
    private static final int DEFAULT_MAX_IMPORT_ROWS = 5000;
    private static final DateTimeFormatter FILENAME_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final I18nMessageService messageService;
    private final I18nMessageBatchPersistHelper batchPersistHelper;
    private final I18nJsonCodec jsonCodec;
    private final I18nImportFeedbackStore feedbackStore;
    private final ExtI18nLanguageMapper languageMapper;
    private final ExtI18nMessageMapper messageMapper;
    private final SolidExtI18nProperties properties;

    /**
     * 构建 JSON/Excel 导入导出服务。
     *
     * @param messageService     词条核心治理服务
     * @param batchPersistHelper 批量落库事务助手
     * @param jsonCodec          JSON 展平编解码器
     * @param feedbackStore      Excel 错误批注暂存器
     * @param languageMapper     语种 Mapper
     * @param messageMapper      词条 Mapper
     * @param properties         多语言扩展配置属性
     */
    public I18nMessageTransferService(
            I18nMessageService messageService,
            I18nMessageBatchPersistHelper batchPersistHelper,
            I18nJsonCodec jsonCodec,
            I18nImportFeedbackStore feedbackStore,
            ExtI18nLanguageMapper languageMapper,
            ExtI18nMessageMapper messageMapper,
            SolidExtI18nProperties properties
    ) {
        this.messageService = messageService;
        this.batchPersistHelper = batchPersistHelper;
        this.jsonCodec = jsonCodec;
        this.feedbackStore = feedbackStore;
        this.languageMapper = languageMapper;
        this.messageMapper = messageMapper;
        this.properties = properties;
    }

    /**
     * 执行整批原子校验 JSON 语言包导入（存在任一错误则零入库返回键级错误明细）。
     *
     * @param rawLocaleCode 目标语种编码
     * @param rawCategory   目标分类（默认 {@code UI}）
     * @param rawStrategy   冲突策略（{@code OVERWRITE}/{@code SKIP}，默认 {@code OVERWRITE}）
     * @param jsonBytes     UTF-8 JSON 字节流
     * @param operator      当前操作人上下文
     * @return 导入汇总结果
     */
    public I18nImportResultVO importJson(
            String rawLocaleCode,
            String rawCategory,
            String rawStrategy,
            byte[] jsonBytes,
            I18nOperatorContext operator
    ) {
        long workTenantId = resolveWorkTenantId(operator);
        String localeCode = messageService.requireExistingLanguage(rawLocaleCode, true);
        I18nMessageCategory category = StringUtils.hasText(rawCategory)
                ? I18nMessageCategory.parseStrict(rawCategory)
                : I18nMessageCategory.UI;
        I18nImportConflictStrategy strategy = I18nImportConflictStrategy.parseOrDefault(rawStrategy);

        JsonFlattenResult flattened = jsonCodec.parseAndFlatten(jsonBytes, category, properties);
        if (flattened.hasErrors()) {
            return I18nImportResultVO.builder()
                    .totalCount(flattened.totalCount())
                    .successCount(0)
                    .createdCount(0)
                    .updatedCount(0)
                    .skippedCount(0)
                    .failCount(flattened.errors().size())
                    .errors(flattened.errors())
                    .feedbackToken(null)
                    .build();
        }

        List<PreparedMessageRow> rows = new ArrayList<>(flattened.entries().size());
        for (Map.Entry<String, String> entry : flattened.entries().entrySet()) {
            rows.add(new PreparedMessageRow(
                    localeCode,
                    category,
                    entry.getKey(),
                    entry.getValue(),
                    CommonStatusEnum.NORMAL.getCode(),
                    null
            ));
        }

        PersistStats stats = batchPersistHelper.persistBatch(
                workTenantId, Map.of(localeCode, rows), strategy
        );
        return I18nImportResultVO.builder()
                .totalCount(flattened.totalCount())
                .successCount(stats.createdCount() + stats.updatedCount() + stats.skippedCount())
                .createdCount(stats.createdCount())
                .updatedCount(stats.updatedCount())
                .skippedCount(stats.skippedCount())
                .failCount(0)
                .errors(Collections.emptyList())
                .feedbackToken(null)
                .build();
    }

    /**
     * 按 {@code FLAT}/{@code NESTED} 与 {@code EFFECTIVE}/{@code OVERRIDE_ONLY} 导出指定语种 JSON 语言包。
     *
     * @param rawLocaleCode 目标语种编码
     * @param rawCategory   可选分类筛选（为空表示全部分类；{@code NESTED} 时建议限定单一前缀无冲突域）
     * @param rawFormat     导出格式（{@code FLAT}/{@code NESTED}）
     * @param rawScope      导出范围（{@code EFFECTIVE}/{@code OVERRIDE_ONLY}）
     * @param operator      当前操作人上下文
     * @return 下载文件名与 UTF-8 JSON 内容
     */
    public ExportJsonPayload exportJson(
            String rawLocaleCode,
            String rawCategory,
            String rawFormat,
            String rawScope,
            I18nOperatorContext operator
    ) {
        long workTenantId = resolveWorkTenantId(operator);
        String localeCode = messageService.requireExistingLanguage(rawLocaleCode, false);
        I18nMessageCategory categoryFilter = StringUtils.hasText(rawCategory)
                ? I18nMessageCategory.parseStrict(rawCategory)
                : null;
        I18nJsonExportFormat format = I18nJsonExportFormat.parseOrDefault(rawFormat);
        I18nExportScope scope = I18nExportScope.parseOrDefault(rawScope);

        Map<String, String> entries = loadMessagesForJsonExport(workTenantId, localeCode, categoryFilter, scope);
        byte[] bytes = jsonCodec.encodeToBytes(entries, format);
        String filename = "i18n_" + localeCode + "_" + scope.name().toLowerCase(Locale.ROOT)
                + "_" + format.name().toLowerCase(Locale.ROOT) + ".json";
        return new ExportJsonPayload(filename, bytes);
    }

    /**
     * 执行整批原子校验 Excel 词条导入（无事务全量校验 ➔ 报错零入库并暂存标红批注工作簿 ➔ 全通过批量落库）。
     *
     * @param originalFilename 上传原始文件名
     * @param fileBytes        Excel 二进制字节数组
     * @param defaultLocale    可选默认语种（Excel 行语种为空时兜底）
     * @param rawStrategy      冲突处理策略（{@code OVERWRITE}/{@code SKIP}）
     * @param operator         当前操作人上下文
     * @return 导入汇总结果
     */
    public I18nImportResultVO importExcel(
            String originalFilename,
            byte[] fileBytes,
            String defaultLocale,
            String rawStrategy,
            I18nOperatorContext operator
    ) {
        validateExcelUpload(originalFilename, fileBytes);
        long workTenantId = resolveWorkTenantId(operator);
        long operatorUserId = operator != null && operator.userId() != null ? operator.userId() : 0L;
        I18nImportConflictStrategy strategy = I18nImportConflictStrategy.parseOrDefault(rawStrategy);

        String fallbackLocale = StringUtils.hasText(defaultLocale)
                ? messageService.requireExistingLanguage(defaultLocale, true)
                : null;
        int maxRows = properties != null && properties.getMaxImportRows() > 0
                ? properties.getMaxImportRows()
                : DEFAULT_MAX_IMPORT_ROWS;

        ExcelReadResult<I18nMessageExcelRow> readResult = parseExcelSafely(fileBytes, maxRows);
        List<ExcelRowData<I18nMessageExcelRow>> rowRecords = readResult != null && readResult.getRowRecords() != null
                ? readResult.getRowRecords()
                : Collections.emptyList();
        List<ExcelErrorRow> excelErrors = new ArrayList<>(
                readResult != null && readResult.getErrors() != null ? readResult.getErrors() : Collections.emptyList()
        );
        Set<Integer> distinctRows = collectDistinctRowIndices(rowRecords, excelErrors);
        int totalCount = distinctRows.size();
        if (totalCount == 0 && excelErrors.isEmpty()) {
            throw new BusinessException(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD, "导入 Excel 不包含任何有效数据行");
        }
        if (totalCount > maxRows) {
            throw new BusinessException(
                    ExtI18nResultCode.IMPORT_LIMIT_EXCEEDED,
                    "导入 Excel 行数（" + totalCount + " 条）超出上限（最大允许 " + maxRows + " 条）"
            );
        }

        // 加载全部语种目录缓存以便批量校验（零 N+1 查库）
        Map<String, ExtI18nLanguage> languageMap = loadLanguageMap();
        List<I18nImportErrorVO> errorVOs = new ArrayList<>();
        for (ExcelErrorRow err : excelErrors) {
            if (err != null) {
                errorVOs.add(toImportErrorVO(err, null, ExtI18nResultCode.INVALID_IMPORT_PAYLOAD.getCode()));
            }
        }

        Map<String, List<PreparedMessageRow>> preparedByLocale = new LinkedHashMap<>();
        Map<String, Integer> seenLocaleKeys = new HashMap<>(rowRecords.size());
        for (ExcelRowData<I18nMessageExcelRow> record : rowRecords) {
            if (record == null || record.data() == null) {
                continue;
            }
            validateAndCollectExcelRow(
                    record.rowIndex(),
                    record.data(),
                    fallbackLocale,
                    languageMap,
                    seenLocaleKeys,
                    preparedByLocale,
                    excelErrors,
                    errorVOs
            );
        }

        if (!errorVOs.isEmpty()) {
            byte[] feedbackBytes = renderFeedbackBytes(fileBytes, excelErrors);
            String feedbackFilename = buildFeedbackFilename(originalFilename);
            String token = feedbackStore.save(workTenantId, operatorUserId, feedbackFilename, feedbackBytes);
            return I18nImportResultVO.builder()
                    .totalCount(totalCount)
                    .successCount(0)
                    .createdCount(0)
                    .updatedCount(0)
                    .skippedCount(0)
                    .failCount(errorVOs.size())
                    .errors(Collections.unmodifiableList(errorVOs))
                    .feedbackToken(token)
                    .build();
        }

        PersistStats stats = batchPersistHelper.persistBatch(workTenantId, preparedByLocale, strategy);
        return I18nImportResultVO.builder()
                .totalCount(totalCount)
                .successCount(stats.createdCount() + stats.updatedCount() + stats.skippedCount())
                .createdCount(stats.createdCount())
                .updatedCount(stats.updatedCount())
                .skippedCount(stats.skippedCount())
                .failCount(0)
                .errors(Collections.emptyList())
                .feedbackToken(null)
                .build();
    }

    /**
     * 按令牌加载标红批注工作簿（强校操作人与工作租户归属）。
     *
     * @param token    批注访问令牌
     * @param operator 当前操作人上下文
     * @return 批注文件载体
     */
    public FeedbackFile loadFeedbackFile(String token, I18nOperatorContext operator) {
        long workTenantId = resolveWorkTenantId(operator);
        long operatorUserId = operator != null && operator.userId() != null ? operator.userId() : 0L;
        return feedbackStore.load(token, workTenantId, operatorUserId);
    }

    /**
     * 准备流式导出 Excel 计划与行数据集（供控制器通过 {@code ExcelWebUtil.exportStreaming} 输出）。
     *
     * @param query    导出筛选条件
     * @param operator 当前操作人上下文
     * @return 导出元数据与行数据
     */
    public PreparedExcelExport prepareExcelExport(I18nMessageExportQuery query, I18nOperatorContext operator) {
        I18nMessageExportQuery safeQuery = query != null ? query : new I18nMessageExportQuery();
        I18nExcelExportMode mode = I18nExcelExportMode.parseOrDefault(safeQuery.getMode());
        List<I18nMessageExcelRow> rows = messageService.listExcelExportRows(safeQuery, operator);
        String timestamp = LocalDateTime.now().format(FILENAME_TIME_FORMATTER);
        String filename = mode == I18nExcelExportMode.MISSING_TEMPLATE
                ? "多语言缺失待补译模板_" + timestamp
                : "多语言词条导出_" + timestamp;
        String sheetName = mode == I18nExcelExportMode.MISSING_TEMPLATE ? "待补译词条" : "多语言词条";
        return new PreparedExcelExport(filename, sheetName, rows);
    }

    private void validateAndCollectExcelRow(
            int rowNum,
            I18nMessageExcelRow row,
            String fallbackLocale,
            Map<String, ExtI18nLanguage> languageMap,
            Map<String, Integer> seenLocaleKeys,
            Map<String, List<PreparedMessageRow>> preparedByLocale,
            List<ExcelErrorRow> excelErrors,
            List<I18nImportErrorVO> errorVOs
    ) {
        String keySnapshot = StringUtils.hasText(row.getMessageKey()) ? row.getMessageKey().trim() : null;
        boolean rowHasError = false;

        // 1. 语种校验
        String rawLocale = StringUtils.hasText(row.getLocaleCode()) ? row.getLocaleCode().trim() : fallbackLocale;
        String normalizedLocale = null;
        if (!StringUtils.hasText(rawLocale)) {
            rowHasError = true;
            addRowError(rowNum, keySnapshot, "localeCode", ExtI18nResultCode.INVALID_LOCALE_CODE,
                    "语种编码不能为空", row.getLocaleCode(), excelErrors, errorVOs);
        } else {
            try {
                normalizedLocale = I18nLocaleSupport.normalizeStrict(rawLocale);
                ExtI18nLanguage lang = languageMap.get(normalizedLocale);
                if (lang == null) {
                    rowHasError = true;
                    addRowError(rowNum, keySnapshot, "localeCode", ExtI18nResultCode.LANGUAGE_NOT_FOUND,
                            "目标语种不存在: " + normalizedLocale, normalizedLocale, excelErrors, errorVOs);
                } else if (!CommonStatusEnum.NORMAL.getCode().equals(lang.getStatus())) {
                    rowHasError = true;
                    addRowError(rowNum, keySnapshot, "localeCode", ExtI18nResultCode.LANGUAGE_DISABLED,
                            "目标语种已停用: " + normalizedLocale, normalizedLocale, excelErrors, errorVOs);
                }
            } catch (BusinessException ex) {
                rowHasError = true;
                addRowError(rowNum, keySnapshot, "localeCode", ExtI18nResultCode.INVALID_LOCALE_CODE,
                        ex.getMessage(), rawLocale, excelErrors, errorVOs);
            }
        }

        // 2. 分类校验
        I18nMessageCategory category = null;
        try {
            category = I18nMessageCategory.parseStrict(row.getCategory());
        } catch (BusinessException ex) {
            rowHasError = true;
            addRowError(rowNum, keySnapshot, "category", ExtI18nResultCode.CATEGORY_PREFIX_MISMATCH,
                    ex.getMessage(), row.getCategory(), excelErrors, errorVOs);
        }

        // 3. 键名、原型污染与分类前缀校验
        ValidationDiagnostic keyDiag = I18nMessageKeyValidator.validateKeyDiagnostic(
                row.getMessageKey(), category, properties
        );
        if (keyDiag != null) {
            rowHasError = true;
            addRowError(rowNum, keySnapshot, "messageKey", keyDiag.resultCode(),
                    keyDiag.message(), row.getMessageKey(), excelErrors, errorVOs);
        }

        // 4. 译文内容非空白及限长校验
        ValidationDiagnostic valDiag = I18nMessageKeyValidator.validateValueDiagnostic(row.getMessageValue(), properties);
        if (valDiag != null) {
            rowHasError = true;
            addRowError(rowNum, keySnapshot, "messageValue", valDiag.resultCode(),
                    valDiag.message(), row.getMessageValue(), excelErrors, errorVOs);
        }

        // 5. 状态文本校验
        Integer statusCode = parseStatusLabel(row.getStatusLabel());
        if (statusCode == null) {
            rowHasError = true;
            addRowError(rowNum, keySnapshot, "statusLabel", ExtI18nResultCode.INVALID_IMPORT_PAYLOAD,
                    "状态仅允许 正常 / 停用 或留空", row.getStatusLabel(), excelErrors, errorVOs);
        }

        // 6. 备注长度校验
        String remark = StringUtils.hasText(row.getRemark()) ? row.getRemark().trim() : null;
        if (remark != null && remark.length() > 255) {
            rowHasError = true;
            addRowError(rowNum, keySnapshot, "remark", ExtI18nResultCode.INVALID_IMPORT_PAYLOAD,
                    "备注长度不能超过 255 个字符", remark, excelErrors, errorVOs);
        }

        // 7. 批内 (localeCode, messageKey) 查重
        if (!rowHasError && normalizedLocale != null && keySnapshot != null) {
            String dupKey = normalizedLocale + "::" + keySnapshot;
            Integer firstRow = seenLocaleKeys.putIfAbsent(dupKey, rowNum);
            if (firstRow != null) {
                rowHasError = true;
                addRowError(rowNum, keySnapshot, "messageKey", ExtI18nResultCode.INVALID_IMPORT_PAYLOAD,
                        "同工作簿内存在重复键（首次出现于第 " + firstRow + " 行）", keySnapshot, excelErrors, errorVOs);
            }
        }

        if (!rowHasError && normalizedLocale != null && category != null && keySnapshot != null && statusCode != null) {
            preparedByLocale.computeIfAbsent(normalizedLocale, k -> new ArrayList<>())
                    .add(new PreparedMessageRow(
                            normalizedLocale, category, keySnapshot, row.getMessageValue(), statusCode, remark
                    ));
        }
    }

    private Map<String, String> loadMessagesForJsonExport(
            long workTenantId,
            String localeCode,
            I18nMessageCategory categoryFilter,
            I18nExportScope scope
    ) {
        return TenantContextHolder.runWithoutTenant(() -> {
            List<Long> targetTenants = (scope == I18nExportScope.OVERRIDE_ONLY
                    || SolidConstants.PLATFORM_TENANT_ID.equals(workTenantId))
                    ? List.of(workTenantId)
                    : List.of(SolidConstants.PLATFORM_TENANT_ID, workTenantId);

            List<ExtI18nMessage> rows = messageMapper.selectList(
                    Wrappers.<ExtI18nMessage>lambdaQuery()
                            .in(ExtI18nMessage::getTenantId, targetTenants)
                            .eq(ExtI18nMessage::getLocaleCode, localeCode)
                            .eq(categoryFilter != null, ExtI18nMessage::getCategory,
                                    categoryFilter != null ? categoryFilter.name() : null)
                            .eq(ExtI18nMessage::getStatus, CommonStatusEnum.NORMAL.getCode())
            );
            if (CollectionUtils.isEmpty(rows)) {
                return Collections.emptyMap();
            }

            Map<String, String> result = new TreeMap<>();
            for (ExtI18nMessage row : rows) {
                if (row != null && SolidConstants.PLATFORM_TENANT_ID.equals(row.getTenantId())
                        && StringUtils.hasText(row.getMessageKey()) && row.getMessageValue() != null) {
                    result.put(row.getMessageKey(), row.getMessageValue());
                }
            }
            if (!SolidConstants.PLATFORM_TENANT_ID.equals(workTenantId)) {
                for (ExtI18nMessage row : rows) {
                    if (row != null && Long.valueOf(workTenantId).equals(row.getTenantId())
                            && StringUtils.hasText(row.getMessageKey()) && row.getMessageValue() != null) {
                        result.put(row.getMessageKey(), row.getMessageValue());
                    }
                }
            }
            return result;
        });
    }

    private Map<String, ExtI18nLanguage> loadLanguageMap() {
        List<ExtI18nLanguage> rows = TenantContextHolder.runWithoutTenant(() -> languageMapper.selectList(Wrappers.emptyWrapper()));
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptyMap();
        }
        Map<String, ExtI18nLanguage> map = new HashMap<>(rows.size());
        for (ExtI18nLanguage lang : rows) {
            if (lang != null && StringUtils.hasText(lang.getLocaleCode())) {
                map.put(lang.getLocaleCode(), lang);
            }
        }
        return map;
    }

    private ExcelReadResult<I18nMessageExcelRow> parseExcelSafely(byte[] fileBytes, int maxRows) {
        try {
            return ExcelUtil.readWithResult(
                    new ByteArrayInputStream(fileBytes),
                    I18nMessageExcelRow.class,
                    HeaderValidationStrategy.LOOSE,
                    Math.max(500, maxRows + 1),
                    maxRows + 1
            );
        } catch (RuntimeException ex) {
            BusinessException limitEx = findRowLimitException(ex);
            if (limitEx != null) {
                throw new BusinessException(ExtI18nResultCode.IMPORT_LIMIT_EXCEEDED, limitEx.getMessage(), limitEx);
            }
            if (ex instanceof BusinessException businessEx) {
                throw new BusinessException(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD, businessEx.getMessage(), businessEx);
            }
            throw new BusinessException(
                    ExtI18nResultCode.INVALID_IMPORT_PAYLOAD,
                    "Excel 文件解析失败，请确认文件为合法 .xlsx 工作簿且表头符合规范",
                    ex
            );
        }
    }

    private static BusinessException findRowLimitException(Throwable throwable) {
        Throwable cursor = throwable;
        for (int depth = 0; cursor != null && depth < 16; depth++) {
            if (cursor instanceof BusinessException be) {
                if (ExtI18nResultCode.IMPORT_LIMIT_EXCEEDED.getCode().equals(be.getCode())) {
                    return be;
                }
                if (Integer.valueOf(CommonResultCode.BAD_REQUEST.getCode()).equals(be.getCode())
                        && be.getMessage() != null && be.getMessage().contains("同步读取安全上限")) {
                    return be;
                }
            }
            cursor = cursor.getCause();
        }
        return null;
    }

    private void validateExcelUpload(String originalFilename, byte[] fileBytes) {
        if (fileBytes == null || fileBytes.length == 0) {
            throw new BusinessException(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD, "上传的 Excel 文件不能为空");
        }
        long maxBytes = properties != null && properties.getMaxExcelImportBytes() > 0
                ? properties.getMaxExcelImportBytes()
                : DEFAULT_MAX_EXCEL_BYTES;
        if (fileBytes.length > maxBytes) {
            throw new BusinessException(
                    ExtI18nResultCode.IMPORT_LIMIT_EXCEEDED,
                    "上传 Excel 文件大小超过上限（最大允许 " + maxBytes + " 字节）"
            );
        }
        if (StringUtils.hasText(originalFilename)
                && !originalFilename.trim().toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
            throw new BusinessException(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD, "仅支持导入 .xlsx 格式 Excel 文件");
        }
    }

    private static byte[] renderFeedbackBytes(byte[] fileBytes, List<ExcelErrorRow> errors) {
        try (ByteArrayInputStream in = new ByteArrayInputStream(fileBytes);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ExcelFeedbackUtil.renderErrorFeedback(in, out, errors);
            return out.toByteArray();
        } catch (IOException | RuntimeException ex) {
            throw new BusinessException(ExtI18nResultCode.INVALID_IMPORT_PAYLOAD, "生成 Excel 错误批注工作簿失败", ex);
        }
    }

    private static String buildFeedbackFilename(String originalFilename) {
        String base = "多语言词条";
        if (StringUtils.hasText(originalFilename)) {
            String trimmed = originalFilename.trim();
            int slash = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
            String clean = slash >= 0 ? trimmed.substring(slash + 1) : trimmed;
            if (clean.toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
                clean = clean.substring(0, clean.length() - 5);
            }
            if (StringUtils.hasText(clean)) {
                base = clean.replaceAll("[\\\\/:*?\"<>|]+", "_");
                if (base.length() > 40) {
                    base = base.substring(0, 40);
                }
            }
        }
        return base + "_错误批注.xlsx";
    }

    private static Integer parseStatusLabel(String label) {
        if (!StringUtils.hasText(label)) {
            return CommonStatusEnum.NORMAL.getCode();
        }
        String trimmed = label.trim();
        if ("正常".equals(trimmed) || "0".equals(trimmed) || "启用".equals(trimmed)) {
            return CommonStatusEnum.NORMAL.getCode();
        }
        if ("停用".equals(trimmed) || "1".equals(trimmed) || "禁用".equals(trimmed)) {
            return CommonStatusEnum.DISABLED.getCode();
        }
        return null;
    }

    private static Set<Integer> collectDistinctRowIndices(
            List<ExcelRowData<I18nMessageExcelRow>> rowRecords,
            List<ExcelErrorRow> errors
    ) {
        Set<Integer> rows = new TreeSet<>();
        if (!CollectionUtils.isEmpty(rowRecords)) {
            for (ExcelRowData<I18nMessageExcelRow> record : rowRecords) {
                if (record != null) {
                    rows.add(record.rowIndex());
                }
            }
        }
        if (!CollectionUtils.isEmpty(errors)) {
            for (ExcelErrorRow err : errors) {
                if (err != null && err.getRowIndex() != null) {
                    rows.add(err.getRowIndex());
                }
            }
        }
        return rows;
    }

    private static void addRowError(
            int rowNum,
            String keyPath,
            String fieldName,
            ExtI18nResultCode resultCode,
            String message,
            String rawValue,
            List<ExcelErrorRow> excelErrors,
            List<I18nImportErrorVO> errorVOs
    ) {
        ExcelErrorRow errorRow = ExcelErrorRow.of(I18nMessageExcelRow.class, rowNum, fieldName, rawValue, message);
        excelErrors.add(errorRow);
        errorVOs.add(toImportErrorVO(errorRow, keyPath, resultCode.getCode()));
    }

    private static I18nImportErrorVO toImportErrorVO(ExcelErrorRow err, String keyPath, Integer errorCode) {
        String col = StringUtils.hasText(err.getColumnName()) ? err.getColumnName() : "整行";
        String raw = err.getInvalidValue() != null ? String.valueOf(err.getInvalidValue()) : null;
        return I18nImportErrorVO.builder()
                .rowNum(err.getRowIndex())
                .keyPath(keyPath)
                .columnName(col)
                .errorCode(errorCode)
                .errorMessage(err.getMessage())
                .rawValue(raw)
                .build();
    }

    private static long resolveWorkTenantId(I18nOperatorContext operator) {
        return operator != null && operator.effectiveTenantId() != null
                ? operator.effectiveTenantId()
                : SolidConstants.PLATFORM_TENANT_ID;
    }

    /**
     * JSON 附件导出载荷。
     *
     * @param filename 下载文件名
     * @param content  UTF-8 JSON 字节流
     */
    public record ExportJsonPayload(String filename, byte[] content) {
    }

    /**
     * 流式 Excel 导出计划载体。
     *
     * @param filename  建议下载文件名（不含扩展名）
     * @param sheetName 工作表名
     * @param rows      行数据集合
     */
    public record PreparedExcelExport(String filename, String sheetName, List<I18nMessageExcelRow> rows) {
    }
}
