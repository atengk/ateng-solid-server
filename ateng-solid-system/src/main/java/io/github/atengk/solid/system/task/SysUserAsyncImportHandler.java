package io.github.atengk.solid.system.task;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.DesensitizeUtil;
import io.github.atengk.boot.excel.enums.HeaderValidationStrategy;
import io.github.atengk.boot.excel.exception.ExcelCancelledException;
import io.github.atengk.boot.excel.listener.BatchValidationListener;
import io.github.atengk.boot.excel.listener.ExcelHeaderValidator;
import io.github.atengk.boot.excel.model.ExcelErrorRow;
import io.github.atengk.boot.excel.model.ExcelRowData;
import io.github.atengk.boot.excel.streaming.StreamingFailSplitWriter;
import io.github.atengk.boot.excel.util.ExcelUtil;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.common.spi.task.AsyncTaskCommitMode;
import io.github.atengk.solid.common.spi.task.AsyncTaskPreviewError;
import io.github.atengk.solid.common.spi.task.AsyncTaskResultSummary;
import io.github.atengk.solid.common.spi.task.AsyncTaskType;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskContext;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskHandler;
import io.github.atengk.solid.system.excel.UserImportDTO;
import io.github.atengk.solid.system.security.SolidDataPermissionHandler;
import io.github.atengk.solid.system.security.SolidDataPermissionHandler.ScopeResolution;
import io.github.atengk.solid.system.service.SysUserExcelService;
import io.github.atengk.solid.system.service.UserBatchPersistHelper;
import io.github.atengk.solid.system.service.UserBatchPersistHelper.PartialBatchPersistResult;
import io.github.atengk.solid.system.service.UserBatchPersistHelper.PreparedImportUser;
import io.github.atengk.solid.system.service.UserImportValidator;
import io.github.atengk.solid.system.service.UserImportValidator.ValidatedImportRow;
import io.github.atengk.solid.system.support.ContactFieldCrypto;
import io.github.atengk.solid.system.support.ImportReferenceCatalogSupport;
import io.github.atengk.solid.system.support.ImportReferenceCatalogSupport.BatchExistingKeys;
import io.github.atengk.solid.system.support.ImportReferenceCatalogSupport.ReferenceCatalog;
import io.github.atengk.solid.system.support.ImportReferenceCatalogSupport.StaticTenantCatalog;
import io.github.atengk.solid.system.support.RbacPrivilegeGuard;
import io.github.atengk.solid.system.support.RbacPrivilegeGuard.ActorPrivilegeContext;
import io.github.atengk.solid.system.support.SystemContextSupport;
import io.github.atengk.solid.system.support.UserContactAndDictSupport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.fesod.sheet.context.AnalysisContext;
import org.apache.fesod.sheet.event.AnalysisEventListener;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * 用户管理 10 万级大批量异步分批导入处理器（{@code sys_user_import}，{@code PARTIAL_COMMIT} 模式）。
 * <p>
 * 严格遵循“前置表头与计行预扫（0 写库拦超限/空表）➔ 任务级字典与跨批去重 ➔ 每批 500 行流式校验、
 * 并行口令哈希与独立短事务部分提交（处理租户配额中途截断与毫秒级并发 {@code DuplicateKeyException}）
 * ➔ 受控临时文件流式《纠错清单.xlsx》与脱敏预览”四阶段架构，绝不触发全表拉库与 POI 批注 OOM。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SysUserAsyncImportHandler implements SolidAsyncTaskHandler {

    /**
     * 任务处理器全局唯一编码
     */
    public static final String TASK_CODE = "sys_user_import";

    private static final int IMPORT_BATCH_SIZE = 500;
    private static final int MAX_IMPORT_ROWS = 100_000;
    private static final int PREVIEW_ERROR_LIMIT = 200;
    private static final int MAX_ERROR_FILENAME_LEN = 64;
    private static final String ERROR_FILE_SUFFIX = "_纠错清单.xlsx";
    private static final String DEFAULT_ERROR_STEM = "用户导入";
    private static final String QUOTA_FULL_MESSAGE = "租户账号配额已满";
    private static final String XLSX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final Pattern CONTROL_CHAR_PATTERN = Pattern.compile("\\p{Cntrl}+");
    private static final Pattern UNSAFE_FILENAME_CHAR_PATTERN = Pattern.compile("[\\\\/:*?\"<>|;'%&=#,]+");
    private static final Pattern MOBILE_11_PATTERN = Pattern.compile("^1[3-9]\\d{9}$");

    private final SysUserExcelService sysUserExcelService;
    private final UserImportValidator userImportValidator;
    private final UserBatchPersistHelper userBatchPersistHelper;
    private final ImportReferenceCatalogSupport referenceCatalogSupport;
    private final SolidDataPermissionHandler dataPermissionHandler;
    private final RbacPrivilegeGuard rbacPrivilegeGuard;
    private final UserContactAndDictSupport userContactAndDictSupport;

    @Override
    public String getTaskCode() {
        return TASK_CODE;
    }

    @Override
    public String getDisplayName() {
        return "用户批量异步导入";
    }

    @Override
    public AsyncTaskType getTaskType() {
        return AsyncTaskType.IMPORT;
    }

    @Override
    public AsyncTaskCommitMode getCommitMode() {
        return AsyncTaskCommitMode.PARTIAL_COMMIT;
    }

    @Override
    public String getRequiredPermission() {
        return "system:user:import";
    }

    @Override
    public boolean isRerunnable() {
        return false;
    }

    @Override
    public boolean isSourceFileRequired() {
        return true;
    }

    @Override
    public Set<String> getAllowedSourceExtensions() {
        return Set.of("xlsx");
    }

    @Override
    public long getMaxSourceFileBytes() {
        return DEFAULT_MAX_SOURCE_FILE_BYTES;
    }

    @Override
    public int getMaxRows() {
        return MAX_IMPORT_ROWS;
    }

    @Override
    public String normalizeAndValidateParams(String rawParamsJson) {
        return "{}";
    }

    @Override
    public String formatDisplayParams(Long tenantId, String normalizedParamsJson) {
        return "{\"commitMode\":\"PARTIAL_COMMIT\",\"batchSize\":" + IMPORT_BATCH_SIZE + "}";
    }

    @Override
    public void execute(SolidAsyncTaskContext context) throws Exception {
        // 1. 阶段 1：前置轻量表头合法性与纯行计数预扫描（0 写库拦空表及 > 100,000 行大文件）
        long totalRows = preScanHeaderAndRowCount(context);
        context.reportTotal(totalRows);

        // 2. 阶段 2：加载任务级静态字典与操作人权限快照（不拉取全库用户），预验强口令并初始化跨批去重集
        Long tenantId = context.getTenantId();
        Long operatorUserId = context.getOperatorUserId();
        boolean allowSuperAdminAssign = context.isOperatorSuperAdmin()
                && SolidConstants.PLATFORM_TENANT_ID.equals(tenantId);
        ScopeResolution actorScope = dataPermissionHandler.resolveActorScope(tenantId, operatorUserId);
        ActorPrivilegeContext actorPrivilege = rbacPrivilegeGuard.resolveActorContext(tenantId, operatorUserId);
        String initPassword = userContactAndDictSupport.resolveAndValidatePassword(tenantId, null);

        StaticTenantCatalog staticCatalog = referenceCatalogSupport.loadStaticTenantCatalog(tenantId);
        Set<Long> exceededRoleIds = rbacPrivilegeGuard.findPrivilegeExceededRoleIds(
                tenantId, actorPrivilege, staticCatalog.activeRolesByCode().values()
        );

        ImportSessionState session = new ImportSessionState(
                tenantId, allowSuperAdminAssign, actorScope, exceededRoleIds, initPassword, staticCatalog
        );

        // 3. 阶段 3：每批 500 行流式校验、并行口令哈希与独立短事务 PARTIAL_COMMIT
        AtomicReference<Path> failTempFileRef = new AtomicReference<>();
        StreamingFailSplitWriter<UserImportDTO> failWriter = createLazyFailWriter(context.getTaskId(), failTempFileRef);

        ExcelCancelledException cancelSignal = null;
        try {
            streamValidateAndCommitBatches(context, totalRows, session, failWriter);
        } catch (ExcelCancelledException ex) {
            cancelSignal = ex;
        } finally {
            // 4. 阶段 4：刷盘封存流式《纠错清单.xlsx》（取消前已有失败行亦须保留）、生成脱敏预览摘要并清理临时文件
            try {
                boolean cancelled = cancelSignal != null;
                boolean interruptedBeforeFlush = cancelled && Thread.interrupted();
                try {
                    finishAndUploadArtifactIfNecessary(context, failWriter, failTempFileRef.get(), cancelled);
                    publishFinalProgressAndSummary(context, totalRows, session, failWriter, cancelled);
                } finally {
                    if (interruptedBeforeFlush) {
                        Thread.currentThread().interrupt();
                    }
                }
            } finally {
                deleteQuietly(failTempFileRef.get());
            }
        }

        if (cancelSignal != null) {
            throw cancelSignal;
        }
    }

    private long preScanHeaderAndRowCount(SolidAsyncTaskContext context) throws Exception {
        PreScanHeaderAndCountListener preScan = new PreScanHeaderAndCountListener(getMaxRows(), context);
        try (InputStream preStream = context.openSourceStream()) {
            try {
                ExcelUtil.reader(preStream)
                        .autoCloseStream(false)
                        .validate(false)
                        .headRowNumber(1)
                        .sheet(0, UserImportDTO.class, preScan)
                        .read();
            } catch (RuntimeException ex) {
                rethrowUnwrappedIfKnown(ex);
                throw new BusinessException(
                        CommonBizResultCode.EXCEL_VALIDATION_FAILED,
                        "Excel 预扫描解析失败，请确认文件未损坏且符合 9 列模板格式",
                        ex
                );
            }
        }
        if (!preScan.isHeaderValidated()) {
            throw new BusinessException(CommonBizResultCode.EXCEL_VALIDATION_FAILED, "导入 Excel 文件缺少合法表头");
        }
        long totalRows = preScan.getRowCount();
        if (totalRows <= 0L) {
            throw new BusinessException(CommonBizResultCode.EXCEL_VALIDATION_FAILED, "导入文件未包含任何有效用户数据行");
        }
        return totalRows;
    }

    private void streamValidateAndCommitBatches(
            SolidAsyncTaskContext context,
            long totalRows,
            ImportSessionState session,
            StreamingFailSplitWriter<UserImportDTO> failWriter
    ) throws Exception {
        BatchValidationListener<UserImportDTO> listener = BatchValidationListener.builder(UserImportDTO.class)
                .batchSize(IMPORT_BATCH_SIZE)
                .headerStrategy(HeaderValidationStrategy.LOOSE)
                .unlimitedErrorRows()
                .rowDataConsumer(batch -> processValidatedRowBatch(context, totalRows, session, batch, failWriter))
                .streamingErrorConsumer(errors -> recordJsrErrors(context, totalRows, session, errors, failWriter))
                .errorBatchSize(IMPORT_BATCH_SIZE)
                .progressConsumer(progress -> reportProgressSafely(context, totalRows, session, "正在分批导入用户数据"))
                .progressInterval(IMPORT_BATCH_SIZE)
                .cancelledChecker(context::isCancelled)
                .build();

        try (InputStream stream = context.openSourceStream()) {
            try {
                ExcelUtil.reader(stream)
                        .autoCloseStream(false)
                        .headRowNumber(1)
                        .sheet(0, UserImportDTO.class, listener)
                        .read();
            } catch (RuntimeException ex) {
                rethrowUnwrappedIfKnown(ex);
                throw new BusinessException(
                        CommonBizResultCode.EXCEL_VALIDATION_FAILED,
                        "Excel 流式解析失败，请检查文件完整性",
                        ex
                );
            }
        }
    }

    private void recordJsrErrors(
            SolidAsyncTaskContext context,
            long totalRows,
            ImportSessionState session,
            List<ExcelErrorRow> errors,
            StreamingFailSplitWriter<UserImportDTO> failWriter
    ) {
        if (errors == null || errors.isEmpty()) {
            return;
        }
        failWriter.writeErrors(errors);
        for (ExcelErrorRow err : errors) {
            if (err != null) {
                session.markRowFailed(err.getRowIndex());
            }
        }
        reportProgressSafely(context, totalRows, session, "正在分批校验与提交用户数据");
    }

    private void processValidatedRowBatch(
            SolidAsyncTaskContext context,
            long totalRows,
            ImportSessionState session,
            List<ExcelRowData<UserImportDTO>> batch,
            StreamingFailSplitWriter<UserImportDTO> failWriter
    ) {
        if (batch == null || batch.isEmpty()) {
            return;
        }
        if (context.isCancelled()) {
            throw new ExcelCancelledException(ExcelCancelledException.Operation.IMPORT, session.processedCount(totalRows));
        }

        // 1. 仅针对当前 <= 500 行批次查询库内唯一键，杜绝全表拉库
        ReferenceCatalog batchCatalog = buildBatchReferenceCatalog(session.tenantId(), session.staticCatalog(), batch);

        // 2. 逐行执行业务语义、数据范围、权限子集与跨批文件内查重校验
        List<BatchValidRow> validRows = new ArrayList<>(batch.size());
        List<ExcelErrorRow> batchErrors = new ArrayList<>();
        for (ExcelRowData<UserImportDTO> record : batch) {
            if (record == null || record.data() == null) {
                continue;
            }
            ValidatedImportRow validated = userImportValidator.validateBatchRow(
                    record.rowIndex(),
                    record.data(),
                    session.allowSuperAdminAssign(),
                    session.actorScope(),
                    session.exceededRoleIds(),
                    batchCatalog,
                    session.seenUsernames(),
                    session.seenPhones(),
                    session.seenEmails(),
                    batchErrors
            );
            if (validated != null) {
                validRows.add(new BatchValidRow(record.rowIndex(), record.data(), validated));
            } else {
                session.markRowFailed(record.rowIndex());
            }
        }
        if (!batchErrors.isEmpty()) {
            failWriter.writeErrors(batchErrors);
        }

        // 3. 若租户账号配额已触顶，跳过口令哈希计算与数据库写入，直接拒绝整批合法行
        if (!validRows.isEmpty()) {
            if (session.quotaExhausted().get()) {
                recordQuotaRejectedRows(validRows, session, failWriter);
            } else {
                List<ValidatedImportRow> validatedOnly = validRows.stream().map(BatchValidRow::validated).toList();
                List<PreparedImportUser> prepared = sysUserExcelService.computeHashesInParallel(
                        validatedOnly, session.initPassword()
                );
                List<PreparedBatchItem> preparedItems = new ArrayList<>(validRows.size());
                for (int i = 0; i < validRows.size(); i++) {
                    BatchValidRow item = validRows.get(i);
                    preparedItems.add(new PreparedBatchItem(item.rowIndex(), item.dto(), prepared.get(i)));
                }
                persistBatchWithQuotaAndDuplicateRecovery(preparedItems, session, failWriter);
            }
        }

        reportProgressSafely(context, totalRows, session, "正在分批校验与提交用户数据");
    }

    private void persistBatchWithQuotaAndDuplicateRecovery(
            List<PreparedBatchItem> items,
            ImportSessionState session,
            StreamingFailSplitWriter<UserImportDTO> failWriter
    ) {
        if (items.isEmpty()) {
            return;
        }
        List<PreparedImportUser> candidates = items.stream().map(PreparedBatchItem::prepared).toList();
        try {
            PartialBatchPersistResult result = userBatchPersistHelper.persistBatchWithPartialQuota(
                    session.tenantId(), candidates
            );
            applyPersistResult(items, result, session, failWriter);
        } catch (DuplicateKeyException conflictEx) {
            log.warn("用户异步导入批内触发并发唯一键冲突，开始精准剔除冲突行并重试: tenantId={}, batchSize={}",
                    session.tenantId(), items.size());
            recoverAndRetryDuplicateBatch(items, session, failWriter);
        }
    }

    private void recoverAndRetryDuplicateBatch(
            List<PreparedBatchItem> items,
            ImportSessionState session,
            StreamingFailSplitWriter<UserImportDTO> failWriter
    ) {
        BatchExistingKeys freshKeys = queryExistingKeysForPrepared(session.tenantId(), items);
        List<PreparedBatchItem> innocentItems = new ArrayList<>(items.size());
        List<ExcelErrorRow> conflictErrors = new ArrayList<>();
        Set<String> seenInMiniBatchUsers = new HashSet<>(items.size());
        Set<String> seenInMiniBatchPhones = new HashSet<>(items.size());
        Set<String> seenInMiniBatchEmails = new HashSet<>(items.size());

        for (PreparedBatchItem item : items) {
            ValidatedImportRow row = item.prepared().row();
            String encryptedPhone = ContactFieldCrypto.encryptPhoneForQuery(row.phone());
            String encryptedEmail = ContactFieldCrypto.encryptEmailForQuery(row.email());
            String conflictMessage = null;
            String conflictField = null;
            String conflictRawValue = null;

            if (freshKeys.existingUsernames().contains(row.username())
                    || !seenInMiniBatchUsers.add(row.username())) {
                conflictField = "用户账号";
                conflictRawValue = row.username();
                conflictMessage = "并发导入冲突：用户账号 " + row.username() + " 在当前租户下已存在";
            } else if (encryptedPhone != null && (freshKeys.existingEncryptedPhones().contains(encryptedPhone)
                    || !seenInMiniBatchPhones.add(encryptedPhone))) {
                conflictField = "手机号码";
                conflictRawValue = item.dto().getPhone();
                conflictMessage = "并发导入冲突：手机号码在当前租户下已被占用";
            } else if (encryptedEmail != null && (freshKeys.existingEncryptedEmails().contains(encryptedEmail)
                    || !seenInMiniBatchEmails.add(encryptedEmail))) {
                conflictField = "电子邮箱";
                conflictRawValue = item.dto().getEmail();
                conflictMessage = "并发导入冲突：电子邮箱在当前租户下已被占用";
            }

            if (conflictMessage != null) {
                conflictErrors.add(ExcelErrorRow.of(
                        UserImportDTO.class,
                        item.rowIndex(),
                        conflictField,
                        conflictRawValue,
                        conflictMessage,
                        item.dto()
                ));
                session.markRowFailed(item.rowIndex());
            } else {
                innocentItems.add(item);
            }
        }

        if (innocentItems.size() == items.size()) {
            // 若数据库唯一键索引与当前有效筛选视图存在罕见差异导致未筛出具体冲突字段，兜底记录整批并发冲突防止任务整体崩溃
            for (PreparedBatchItem item : items) {
                conflictErrors.add(ExcelErrorRow.ofRow(
                        item.rowIndex(), "并发唯一键冲突，无法写入当前用户", item.dto()
                ));
                session.markRowFailed(item.rowIndex());
            }
            failWriter.writeErrors(conflictErrors);
            return;
        }

        if (!conflictErrors.isEmpty()) {
            failWriter.writeErrors(conflictErrors);
        }
        if (innocentItems.isEmpty()) {
            return;
        }

        List<PreparedImportUser> retryUsers = innocentItems.stream().map(PreparedBatchItem::prepared).toList();
        try {
            PartialBatchPersistResult retryResult = userBatchPersistHelper.persistBatchWithPartialQuota(
                    session.tenantId(), retryUsers
            );
            applyPersistResult(innocentItems, retryResult, session, failWriter);
        } catch (DuplicateKeyException secondConflict) {
            List<ExcelErrorRow> secondaryErrors = new ArrayList<>(innocentItems.size());
            for (PreparedBatchItem item : innocentItems) {
                secondaryErrors.add(ExcelErrorRow.ofRow(
                        item.rowIndex(), "并发重试仍触发唯一键冲突，请核对后重传", item.dto()
                ));
                session.markRowFailed(item.rowIndex());
            }
            failWriter.writeErrors(secondaryErrors);
        }
    }

    private void applyPersistResult(
            List<PreparedBatchItem> items,
            PartialBatchPersistResult result,
            ImportSessionState session,
            StreamingFailSplitWriter<UserImportDTO> failWriter
    ) {
        if (result.insertedCount() > 0) {
            session.successCount().addAndGet(result.insertedCount());
        }
        if (result.quotaExhausted()) {
            session.quotaExhausted().set(true);
            int startRejected = Math.max(0, result.insertedCount());
            List<ExcelErrorRow> quotaErrors = new ArrayList<>();
            for (int i = startRejected; i < items.size(); i++) {
                PreparedBatchItem rejectedItem = items.get(i);
                quotaErrors.add(ExcelErrorRow.of(
                        UserImportDTO.class,
                        rejectedItem.rowIndex(),
                        "用户账号",
                        rejectedItem.dto().getUsername(),
                        QUOTA_FULL_MESSAGE,
                        rejectedItem.dto()
                ));
                session.markRowFailed(rejectedItem.rowIndex());
            }
            if (!quotaErrors.isEmpty()) {
                failWriter.writeErrors(quotaErrors);
            }
        }
    }

    private void recordQuotaRejectedRows(
            List<BatchValidRow> validRows,
            ImportSessionState session,
            StreamingFailSplitWriter<UserImportDTO> failWriter
    ) {
        List<ExcelErrorRow> quotaErrors = new ArrayList<>(validRows.size());
        for (BatchValidRow row : validRows) {
            quotaErrors.add(ExcelErrorRow.of(
                    UserImportDTO.class,
                    row.rowIndex(),
                    "用户账号",
                    row.dto().getUsername(),
                    QUOTA_FULL_MESSAGE,
                    row.dto()
            ));
            session.markRowFailed(row.rowIndex());
        }
        failWriter.writeErrors(quotaErrors);
    }

    private ReferenceCatalog buildBatchReferenceCatalog(
            Long tenantId,
            StaticTenantCatalog staticCatalog,
            List<ExcelRowData<UserImportDTO>> batch
    ) {
        Set<String> usernames = new LinkedHashSet<>(batch.size());
        Set<String> plainPhones = new LinkedHashSet<>(batch.size());
        Set<String> plainEmails = new LinkedHashSet<>(batch.size());
        for (ExcelRowData<UserImportDTO> record : batch) {
            if (record == null || record.data() == null) {
                continue;
            }
            UserImportDTO dto = record.data();
            String username = SystemContextSupport.trimToNull(dto.getUsername());
            if (username != null) {
                usernames.add(username);
            }
            String phone = ContactFieldCrypto.normalizePhone(dto.getPhone());
            if (phone != null) {
                plainPhones.add(phone);
            }
            String email = ContactFieldCrypto.normalizeEmail(dto.getEmail());
            if (email != null) {
                plainEmails.add(email);
            }
        }
        BatchExistingKeys existingKeys = referenceCatalogSupport.loadBatchExistingKeys(
                tenantId,
                usernames,
                ContactFieldCrypto.encryptPhonesForQuery(plainPhones),
                ContactFieldCrypto.encryptEmailsForQuery(plainEmails)
        );
        return staticCatalog.withExistingKeys(existingKeys);
    }

    private BatchExistingKeys queryExistingKeysForPrepared(Long tenantId, List<PreparedBatchItem> items) {
        Set<String> usernames = new LinkedHashSet<>(items.size());
        Set<String> plainPhones = new LinkedHashSet<>(items.size());
        Set<String> plainEmails = new LinkedHashSet<>(items.size());
        for (PreparedBatchItem item : items) {
            ValidatedImportRow row = item.prepared().row();
            if (StringUtils.hasText(row.username())) {
                usernames.add(row.username());
            }
            if (StringUtils.hasText(row.phone())) {
                plainPhones.add(row.phone());
            }
            if (StringUtils.hasText(row.email())) {
                plainEmails.add(row.email());
            }
        }
        return referenceCatalogSupport.loadBatchExistingKeys(
                tenantId,
                usernames,
                ContactFieldCrypto.encryptPhonesForQuery(plainPhones),
                ContactFieldCrypto.encryptEmailsForQuery(plainEmails)
        );
    }

    private void finishAndUploadArtifactIfNecessary(
            SolidAsyncTaskContext context,
            StreamingFailSplitWriter<UserImportDTO> failWriter,
            Path failTempFile,
            boolean cancelled
    ) throws Exception {
        try {
            failWriter.finish();
        } finally {
            failWriter.close();
        }
        if (!failWriter.hasWrittenRows() || failTempFile == null || !Files.exists(failTempFile)) {
            return;
        }
        String artifactName = buildErrorListFilename(context.getSourceFilename());
        try {
            context.writeArtifact(artifactName, XLSX_CONTENT_TYPE, out -> Files.copy(failTempFile, out));
        } catch (Exception ex) {
            if (cancelled) {
                log.warn("取消任务封存已采集纠错清单失败（仍保留已提交批次计数）: taskId={}, error={}",
                        context.getTaskId(), ex.getMessage());
                return;
            }
            throw ex;
        }
    }

    private void publishFinalProgressAndSummary(
            SolidAsyncTaskContext context,
            long totalRows,
            ImportSessionState session,
            StreamingFailSplitWriter<UserImportDTO> failWriter,
            boolean cancelled
    ) {
        long finalSuccess = session.successCount().get();
        long finalFail = session.failedRowCount();
        long finalProcessed = Math.min(totalRows, finalSuccess + finalFail);
        String stageMsg = cancelled
                ? "任务已取消（已提交 " + finalSuccess + " 条，失败 " + finalFail + " 条）"
                : "批量导入完成（成功 " + finalSuccess + " 条，失败 " + finalFail + " 条）";
        context.reportProgress(finalProcessed, finalSuccess, finalFail, stageMsg);

        List<AsyncTaskPreviewError> maskedPreview = maskPreviewErrors(failWriter.getPreviewErrors());
        boolean truncated = failWriter.isTruncated() || finalFail > maskedPreview.size();
        Map<String, Object> extra = Map.of(
                "batchSize", IMPORT_BATCH_SIZE,
                "quotaExhausted", session.quotaExhausted().get(),
                "errorFileGenerated", failWriter.hasWrittenRows()
        );
        context.setResultSummary(new AsyncTaskResultSummary(
                totalRows, finalProcessed, finalSuccess, finalFail, truncated, maskedPreview, extra
        ));
    }

    private void reportProgressSafely(
            SolidAsyncTaskContext context,
            long totalRows,
            ImportSessionState session,
            String stageMessage
    ) {
        long success = session.successCount().get();
        long fail = session.failedRowCount();
        long processed = Math.min(totalRows, success + fail);
        context.reportProgress(processed, success, fail, stageMessage);
    }

    static List<AsyncTaskPreviewError> maskPreviewErrors(List<ExcelErrorRow> rawErrors) {
        if (rawErrors == null || rawErrors.isEmpty()) {
            return Collections.emptyList();
        }
        List<AsyncTaskPreviewError> masked = new ArrayList<>(Math.min(PREVIEW_ERROR_LIMIT, rawErrors.size()));
        for (ExcelErrorRow err : rawErrors) {
            if (err == null) {
                continue;
            }
            if (masked.size() >= PREVIEW_ERROR_LIMIT) {
                break;
            }
            String columnName = StringUtils.hasText(err.getColumnName()) ? err.getColumnName() : "整行";
            String rawValue = err.getInvalidValue() != null ? String.valueOf(err.getInvalidValue()) : null;
            String maskedValue = maskSensitiveRawValueIfNeeded(err.getFieldName(), columnName, rawValue);
            masked.add(new AsyncTaskPreviewError(err.getRowIndex(), columnName, err.getMessage(), maskedValue));
        }
        return masked.isEmpty() ? Collections.emptyList() : Collections.unmodifiableList(masked);
    }

    private static String maskSensitiveRawValueIfNeeded(String fieldName, String columnName, String rawValue) {
        if (!StringUtils.hasText(rawValue)) {
            return rawValue;
        }
        String trimmed = rawValue.trim();
        boolean isPhone = "phone".equalsIgnoreCase(fieldName)
                || (columnName != null && (columnName.contains("手机") || "phone".equalsIgnoreCase(columnName.trim())));
        if (isPhone) {
            if (MOBILE_11_PATTERN.matcher(trimmed).matches()) {
                return DesensitizeUtil.mobilePhone(trimmed);
            }
            return trimmed.length() <= 4 ? "****" : DesensitizeUtil.keepHeadAndTail(trimmed, 3, 2);
        }
        boolean isEmail = "email".equalsIgnoreCase(fieldName)
                || (columnName != null && (columnName.contains("邮箱") || "email".equalsIgnoreCase(columnName.trim())));
        if (isEmail) {
            if (trimmed.indexOf('@') > 0) {
                return DesensitizeUtil.email(trimmed);
            }
            return trimmed.length() <= 4 ? "****" : DesensitizeUtil.keepHeadAndTail(trimmed, 2, 2);
        }
        return rawValue;
    }

    private static StreamingFailSplitWriter<UserImportDTO> createLazyFailWriter(
            Long taskId,
            AtomicReference<Path> tempFileRef
    ) {
        Supplier<OutputStream> lazyTempOut = () -> {
            try {
                Path tempFile = Files.createTempFile("solid-user-import-fail-" + taskId + "-", ".xlsx");
                tempFileRef.set(tempFile);
                return new BufferedOutputStream(Files.newOutputStream(tempFile));
            } catch (IOException ex) {
                throw new UncheckedIOException("创建流式纠错临时文件失败", ex);
            }
        };
        return new StreamingFailSplitWriter<>(lazyTempOut, UserImportDTO.class)
                .baseSheetName("导入纠错清单")
                .includeRowIndexColumn(true)
                .enableCellComments(false)
                .maxPreviewErrors(PREVIEW_ERROR_LIMIT);
    }

    static String buildErrorListFilename(String sourceFilename) {
        String baseName = DEFAULT_ERROR_STEM;
        if (StringUtils.hasText(sourceFilename)) {
            String clean = CONTROL_CHAR_PATTERN.matcher(sourceFilename).replaceAll("").trim();
            int slash = Math.max(clean.lastIndexOf('/'), clean.lastIndexOf('\\'));
            String filenameOnly = slash >= 0 ? clean.substring(slash + 1) : clean;
            int dot = filenameOnly.lastIndexOf('.');
            String stem = dot >= 0 ? filenameOnly.substring(0, dot) : filenameOnly;
            stem = UNSAFE_FILENAME_CHAR_PATTERN.matcher(stem).replaceAll("");
            while (stem.contains("..")) {
                stem = stem.replace("..", "");
            }
            stem = trimDotsAndWhitespace(stem);
            int maxStemLen = MAX_ERROR_FILENAME_LEN - ERROR_FILE_SUFFIX.length();
            if (stem.length() > maxStemLen) {
                int end = maxStemLen;
                if (Character.isHighSurrogate(stem.charAt(end - 1))) {
                    end--;
                }
                stem = trimDotsAndWhitespace(stem.substring(0, Math.max(0, end)));
            }
            if (StringUtils.hasText(stem)) {
                baseName = stem;
            }
        }
        return baseName + ERROR_FILE_SUFFIX;
    }

    private static String trimDotsAndWhitespace(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && (Character.isWhitespace(value.charAt(start)) || value.charAt(start) == '.')) {
            start++;
        }
        while (end > start && (Character.isWhitespace(value.charAt(end - 1)) || value.charAt(end - 1) == '.')) {
            end--;
        }
        return value.substring(start, end);
    }

    private static void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException ex) {
            log.warn("清理用户异步导入临时纠错文件失败: path={}", path, ex);
        }
    }

    private static void rethrowUnwrappedIfKnown(Throwable ex) {
        ExcelCancelledException cancelled = findCause(ex, ExcelCancelledException.class);
        if (cancelled != null) {
            throw cancelled;
        }
        BusinessException biz = findCause(ex, BusinessException.class);
        if (biz != null) {
            throw biz;
        }
    }

    private static <T extends Throwable> T findCause(Throwable ex, Class<T> targetType) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (targetType.isInstance(cursor)) {
                return targetType.cast(cursor);
            }
            cursor = cursor.getCause();
        }
        return null;
    }

    private static final class PreScanHeaderAndCountListener extends AnalysisEventListener<UserImportDTO> {

        private final int maxRows;
        private final SolidAsyncTaskContext taskContext;
        private final List<Map<Integer, String>> headRows = new ArrayList<>(2);
        private boolean headerValidated = false;
        private long rowCount = 0L;

        private PreScanHeaderAndCountListener(int maxRows, SolidAsyncTaskContext taskContext) {
            this.maxRows = maxRows;
            this.taskContext = taskContext;
        }

        @Override
        public void invokeHeadMap(Map<Integer, String> headMap, AnalysisContext context) {
            if (headMap != null) {
                headRows.add(headMap);
            }
            if (!headerValidated && !headRows.isEmpty()) {
                ExcelHeaderValidator.validate(UserImportDTO.class, headRows, HeaderValidationStrategy.LOOSE);
                headerValidated = true;
            }
        }

        @Override
        public void invoke(UserImportDTO data, AnalysisContext context) {
            if ((rowCount & 255L) == 0L && taskContext.isCancelled()) {
                throw new ExcelCancelledException(ExcelCancelledException.Operation.IMPORT, rowCount);
            }
            rowCount++;
            if (maxRows > 0 && rowCount > maxRows) {
                throw new BusinessException(
                        CommonBizResultCode.EXCEL_VALIDATION_FAILED,
                        "单次异步导入上限为 " + maxRows + " 行（当前文件已超出上限），请拆分后导入"
                );
            }
        }

        @Override
        public void doAfterAllAnalysed(AnalysisContext context) {
            // 汇总阶段无需缓冲数据
        }

        boolean isHeaderValidated() {
            return headerValidated;
        }

        long getRowCount() {
            return rowCount;
        }
    }

    private static final class ImportSessionState {

        private final Long tenantId;
        private final boolean allowSuperAdminAssign;
        private final ScopeResolution actorScope;
        private final Set<Long> exceededRoleIds;
        private final String initPassword;
        private final StaticTenantCatalog staticCatalog;
        private final Map<String, Integer> seenUsernames = new HashMap<>(1024);
        private final Map<String, Integer> seenPhones = new HashMap<>(1024);
        private final Map<String, Integer> seenEmails = new HashMap<>(1024);
        private final BitSet failedRowBits = new BitSet(1024);
        private final AtomicLong successCount = new AtomicLong(0L);
        private final AtomicBoolean quotaExhausted = new AtomicBoolean(false);

        private ImportSessionState(
                Long tenantId,
                boolean allowSuperAdminAssign,
                ScopeResolution actorScope,
                Set<Long> exceededRoleIds,
                String initPassword,
                StaticTenantCatalog staticCatalog
        ) {
            this.tenantId = tenantId;
            this.allowSuperAdminAssign = allowSuperAdminAssign;
            this.actorScope = actorScope;
            this.exceededRoleIds = exceededRoleIds;
            this.initPassword = initPassword;
            this.staticCatalog = staticCatalog;
        }

        Long tenantId() {
            return tenantId;
        }

        boolean allowSuperAdminAssign() {
            return allowSuperAdminAssign;
        }

        ScopeResolution actorScope() {
            return actorScope;
        }

        Set<Long> exceededRoleIds() {
            return exceededRoleIds;
        }

        String initPassword() {
            return initPassword;
        }

        StaticTenantCatalog staticCatalog() {
            return staticCatalog;
        }

        Map<String, Integer> seenUsernames() {
            return seenUsernames;
        }

        Map<String, Integer> seenPhones() {
            return seenPhones;
        }

        Map<String, Integer> seenEmails() {
            return seenEmails;
        }

        AtomicLong successCount() {
            return successCount;
        }

        AtomicBoolean quotaExhausted() {
            return quotaExhausted;
        }

        void markRowFailed(Integer rowIndex) {
            if (rowIndex != null && rowIndex > 0) {
                synchronized (failedRowBits) {
                    failedRowBits.set(rowIndex);
                }
            }
        }

        long failedRowCount() {
            synchronized (failedRowBits) {
                return failedRowBits.cardinality();
            }
        }

        long processedCount(long totalRows) {
            return Math.min(totalRows, successCount.get() + failedRowCount());
        }
    }

    private record BatchValidRow(int rowIndex, UserImportDTO dto, ValidatedImportRow validated) {
    }

    private record PreparedBatchItem(int rowIndex, UserImportDTO dto, PreparedImportUser prepared) {
    }
}
