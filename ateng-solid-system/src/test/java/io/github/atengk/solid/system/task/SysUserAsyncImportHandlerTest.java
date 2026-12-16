package io.github.atengk.solid.system.task;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.excel.exception.ExcelCancelledException;
import io.github.atengk.boot.mybatisplus.handler.EncryptTypeHandler;
import io.github.atengk.solid.common.spi.task.AsyncTaskCommitMode;
import io.github.atengk.solid.common.spi.task.AsyncTaskPreviewError;
import io.github.atengk.solid.common.spi.task.AsyncTaskResultSummary;
import io.github.atengk.solid.common.spi.task.AsyncTaskType;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskContext;
import io.github.atengk.solid.system.excel.UserImportDTO;
import io.github.atengk.solid.system.properties.SolidSystemProperties;
import io.github.atengk.solid.system.security.SolidDataPermissionHandler;
import io.github.atengk.solid.system.security.SolidDataPermissionHandler.ScopeResolution;
import io.github.atengk.solid.system.service.SysUserExcelService;
import io.github.atengk.solid.system.service.UserBatchPersistHelper;
import io.github.atengk.solid.system.service.UserBatchPersistHelper.PartialBatchPersistResult;
import io.github.atengk.solid.system.service.UserBatchPersistHelper.PreparedImportUser;
import io.github.atengk.solid.system.service.UserImportValidator;
import io.github.atengk.solid.system.service.UserImportValidator.ValidatedImportRow;
import io.github.atengk.solid.system.support.ContactFieldCrypto;
import io.github.atengk.solid.system.support.ImportDeptPathResolver.DeptLookupIndex;
import io.github.atengk.solid.system.support.ImportFeedbackStore;
import io.github.atengk.solid.system.support.ImportReferenceCatalogSupport;
import io.github.atengk.solid.system.support.ImportReferenceCatalogSupport.BatchExistingKeys;
import io.github.atengk.solid.system.support.ImportReferenceCatalogSupport.StaticTenantCatalog;
import io.github.atengk.solid.system.support.RbacPrivilegeGuard;
import io.github.atengk.solid.system.support.RbacPrivilegeGuard.ActorPrivilegeContext;
import io.github.atengk.solid.system.support.TenantQuotaGuard;
import io.github.atengk.solid.system.support.UserContactAndDictSupport;
import io.github.atengk.solid.system.support.UserContactAndDictSupport.GenderDictionary;
import io.github.atengk.solid.system.support.UserImportSemaphoreCoordinator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * {@link SysUserAsyncImportHandler} 前置预扫拦截、跨批查重与 {@code PARTIAL_COMMIT}、
 * 流式无批注《纠错清单.xlsx》脱敏预览、配额截断、并发 {@link DuplicateKeyException} 重试及取消封存单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class SysUserAsyncImportHandlerTest {

    private static final String TEST_CRYPTO_KEY = "ateng-solid-test-deterministic-key-32b";
    private static final List<String> STANDARD_HEADERS = List.of(
            "用户账号", "用户昵称", "归属部门", "岗位编码", "角色编码", "手机号码", "电子邮箱", "性别", "状态"
    );

    @BeforeAll
    static void initCryptoKey() {
        EncryptTypeHandler.setGlobalSecretKey(TEST_CRYPTO_KEY);
    }

    @Test
    @DisplayName("前置预扫应当在 0 写库下拦截空文件与错表头，并严格核验元数据")
    void shouldRejectEmptyFileAndBadHeaderZeroDbWritesInPreScan() throws Exception {
        UserBatchPersistHelper persistHelper = mock(UserBatchPersistHelper.class);
        SysUserAsyncImportHandler handler = buildHandler(mock(ImportReferenceCatalogSupport.class), persistHelper);

        assertThat(handler.getTaskCode()).isEqualTo("sys_user_import");
        assertThat(handler.getTaskType()).isEqualTo(AsyncTaskType.IMPORT);
        assertThat(handler.getCommitMode()).isEqualTo(AsyncTaskCommitMode.PARTIAL_COMMIT);
        assertThat(handler.getRequiredPermission()).isEqualTo("system:user:import");
        assertThat(handler.isRerunnable()).isFalse();
        assertThat(handler.isSourceFileRequired()).isTrue();
        assertThat(handler.getAllowedSourceExtensions()).containsExactly("xlsx");
        assertThat(handler.getMaxRows()).isEqualTo(100_000);

        byte[] emptyDataSheet = buildWorkbook(STANDARD_HEADERS, List.of());
        RecordingImportContext emptyCtx = new RecordingImportContext(10L, emptyDataSheet, "empty.xlsx");
        assertThatThrownBy(() -> handler.execute(emptyCtx))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(persistHelper);

        byte[] badHeaderSheet = buildWorkbook(List.of("错列A", "错列B"), List.of(List.of("u1", "nick")));
        RecordingImportContext badHeaderCtx = new RecordingImportContext(10L, badHeaderSheet, "bad.xlsx");
        assertThatThrownBy(() -> handler.execute(badHeaderCtx))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(persistHelper);
    }

    @Test
    @DisplayName("混合合法与非法多批导入应当完成 PARTIAL_COMMIT、生成无批注纠错清单并掩码手机/邮箱预览")
    void shouldPartialCommitGenerateErrorWorkbookWithoutCommentsAndMaskPreviewPii() throws Exception {
        ImportReferenceCatalogSupport catalogSupport = mock(ImportReferenceCatalogSupport.class);
        when(catalogSupport.loadStaticTenantCatalog(10L)).thenReturn(emptyStaticCatalog());
        when(catalogSupport.loadBatchExistingKeys(eq(10L), anyCollection(), anyCollection(), anyCollection()))
                .thenReturn(BatchExistingKeys.EMPTY);

        UserBatchPersistHelper persistHelper = mock(UserBatchPersistHelper.class);
        when(persistHelper.persistBatchWithPartialQuota(eq(10L), anyList()))
                .thenAnswer(inv -> {
                    List<PreparedImportUser> batch = inv.getArgument(1);
                    return new PartialBatchPersistResult(batch.size(), List.of(), false);
                });

        SysUserAsyncImportHandler handler = buildHandler(catalogSupport, persistHelper);

        List<List<String>> rows = List.of(
                List.of("u_ok_1", "合法一", "", "", "", "13800138001", "ok1@example.com", "男", "正常"),
                List.of("u_bad_phone", "坏手机", "", "", "", "12345badphone", "bad@example.com", "男", "正常"),
                List.of("u_ok_1", "文件内重复", "", "", "", "13800138002", "ok2@example.com", "男", "正常"),
                List.of("u_bad_mail", "坏邮箱", "", "", "", "13800138003", "not-an-email-addr", "女", "停用"),
                List.of("u_ok_2", "合法二", "", "", "", "13800138004", "ok3@example.com", "男", "正常")
        );
        byte[] workbookBytes = buildWorkbook(STANDARD_HEADERS, rows);
        RecordingImportContext ctx = new RecordingImportContext(10L, workbookBytes, "staff_batch.xlsx");

        handler.execute(ctx);

        assertThat(ctx.totalCount).isEqualTo(5L);
        assertThat(ctx.summary).isNotNull();
        assertThat(ctx.summary.successCount()).isEqualTo(2L);
        assertThat(ctx.summary.failCount()).isEqualTo(3L);
        assertThat(ctx.summary.processedCount()).isEqualTo(5L);
        assertThat(ctx.artifactFilename).isEqualTo("staff_batch_纠错清单.xlsx");
        assertThat(ctx.artifactBytes).isNotEmpty();

        // 校验前 200 条摘要已对手机与邮箱列掩码
        List<AsyncTaskPreviewError> previews = ctx.summary.previewErrors();
        assertThat(previews).hasSize(3);
        assertThat(previews)
                .anySatisfy(err -> {
                    assertThat(err.columnName()).contains("手机");
                    assertThat(err.rawValue()).doesNotContain("12345badphone").contains("*");
                })
                .anySatisfy(err -> {
                    assertThat(err.columnName()).contains("邮箱");
                    assertThat(err.rawValue()).doesNotContain("not-an-email-addr").contains("*");
                });

        // 校验生成的《纠错清单.xlsx》数据行无 POI 悬浮批注（仅允许模板表头自带 @ExcelPrompt）且包含所有错误行
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(ctx.artifactBytes))) {
            Sheet sheet = wb.getSheetAt(0);
            assertThat(sheet.getCellComments().keySet().stream()
                    .filter(addr -> addr.getRow() > 0)
                    .toList()).isEmpty();
            assertThat(sheet.getLastRowNum()).isEqualTo(3);
        }
    }

    @Test
    @DisplayName("并发 DuplicateKeyException 应当精确剔除冲突行并重试落库无辜行；租户配额截断后余下整批停止写库")
    void shouldRecoverConcurrentDuplicateKeysAndTruncateOnQuotaExhaustion() throws Exception {
        ImportReferenceCatalogSupport catalogSupport = mock(ImportReferenceCatalogSupport.class);
        when(catalogSupport.loadStaticTenantCatalog(20L)).thenReturn(emptyStaticCatalog());
        // 首次批次校验库内空，并发提交时 u_race_dup 与库冲突
        String dupEncryptedPhone = ContactFieldCrypto.encryptPhoneForQuery("13911112222");
        when(catalogSupport.loadBatchExistingKeys(eq(20L), anyCollection(), anyCollection(), anyCollection()))
                .thenReturn(BatchExistingKeys.EMPTY)
                .thenReturn(new BatchExistingKeys(Set.of("u_race_dup"), Set.of(dupEncryptedPhone), Set.of()));

        UserBatchPersistHelper persistHelper = mock(UserBatchPersistHelper.class);
        AtomicInteger callSeq = new AtomicInteger(0);
        when(persistHelper.persistBatchWithPartialQuota(eq(20L), anyList()))
                .thenAnswer(inv -> {
                    int call = callSeq.incrementAndGet();
                    List<PreparedImportUser> batch = inv.getArgument(1);
                    if (call == 1) {
                        throw new DuplicateKeyException("uk_tenant_username");
                    }
                    // 重试剩余 3 个无辜用户时，租户只剩 2 个配额 -> 前 2 个成功，最后 1 个被配额截断
                    assertThat(batch).extracting(p -> p.row().username())
                            .containsExactly("u_clean_1", "u_clean_2", "u_quota_cut");
                    return new PartialBatchPersistResult(2, List.of(batch.get(2)), true);
                });

        SysUserAsyncImportHandler handler = buildHandler(catalogSupport, persistHelper);
        List<List<String>> rows = List.of(
                List.of("u_clean_1", "无辜一", "", "", "", "13800000001", "", "男", "正常"),
                List.of("u_race_dup", "竞态重", "", "", "", "13911112222", "", "男", "正常"),
                List.of("u_clean_2", "无辜二", "", "", "", "13800000002", "", "男", "正常"),
                List.of("u_quota_cut", "配额超", "", "", "", "13800000003", "", "男", "正常")
        );
        RecordingImportContext ctx = new RecordingImportContext(20L, buildWorkbook(STANDARD_HEADERS, rows), "race.xlsx");

        handler.execute(ctx);

        verify(persistHelper, times(2)).persistBatchWithPartialQuota(eq(20L), anyList());
        assertThat(ctx.summary.successCount()).isEqualTo(2L);
        assertThat(ctx.summary.failCount()).isEqualTo(2L);
        assertThat(ctx.artifactBytes).isNotEmpty();
        assertThat(ctx.summary.previewErrors())
                .anySatisfy(err -> assertThat(err.errorMessage()).contains("并发导入冲突"))
                .anySatisfy(err -> assertThat(err.errorMessage()).contains("租户账号配额已满"));
    }

    @Test
    @DisplayName("运行中取消应当保留已提交计数并封存取消前采集到的纠错清单后抛出 ExcelCancelledException")
    void shouldSealErrorArtifactAndPreserveCountsWhenCancelledMidStream() throws Exception {
        ImportReferenceCatalogSupport catalogSupport = mock(ImportReferenceCatalogSupport.class);
        when(catalogSupport.loadStaticTenantCatalog(30L)).thenReturn(emptyStaticCatalog());
        when(catalogSupport.loadBatchExistingKeys(eq(30L), anyCollection(), anyCollection(), anyCollection()))
                .thenReturn(BatchExistingKeys.EMPTY);

        UserBatchPersistHelper persistHelper = mock(UserBatchPersistHelper.class);
        when(persistHelper.persistBatchWithPartialQuota(eq(30L), anyList()))
                .thenAnswer(inv -> {
                    List<PreparedImportUser> list = inv.getArgument(1);
                    return new PartialBatchPersistResult(list.size(), List.of(), false);
                });

        SysUserAsyncImportHandler handler = buildHandler(catalogSupport, persistHelper);

        // 构造 600 行数据：第 1 行错行（触发 error），第 2..502 行触发第一批 500 行落库后主动置取消标记
        List<List<String>> rows = new ArrayList<>(600);
        rows.add(List.of("x", "坏首行", "", "", "", "bad_phone", "", "男", "正常"));
        for (int i = 1; i < 600; i++) {
            String phone = String.format("139%08d", i);
            rows.add(List.of("user_b_" + i, "用户" + i, "", "", "", phone, "", "男", "正常"));
        }
        RecordingImportContext ctx = new RecordingImportContext(30L, buildWorkbook(STANDARD_HEADERS, rows), "big.xlsx");

        // 第一批落库提交时触发取消信号
        when(persistHelper.persistBatchWithPartialQuota(eq(30L), anyList()))
                .thenAnswer(inv -> {
                    ctx.cancelled.set(true);
                    List<PreparedImportUser> list = inv.getArgument(1);
                    return new PartialBatchPersistResult(list.size(), List.of(), false);
                });

        assertThatThrownBy(() -> handler.execute(ctx))
                .isInstanceOf(ExcelCancelledException.class);
        assertThat(ctx.summary).isNotNull();
        assertThat(ctx.summary.successCount()).isGreaterThan(0L);
        assertThat(ctx.summary.failCount()).isGreaterThan(0L);
        assertThat(ctx.artifactBytes).isNotEmpty();
    }

    private static SysUserAsyncImportHandler buildHandler(
            ImportReferenceCatalogSupport catalogSupport,
            UserBatchPersistHelper persistHelper
    ) {
        TenantQuotaGuard quotaGuard = mock(TenantQuotaGuard.class);
        RbacPrivilegeGuard privilegeGuard = mock(RbacPrivilegeGuard.class);
        when(privilegeGuard.resolveActorContext(anyLong(), anyLong())).thenReturn(ActorPrivilegeContext.UNRESTRICTED);
        when(privilegeGuard.findPrivilegeExceededRoleIds(anyLong(), any(), anyCollection()))
                .thenReturn(Collections.emptySet());

        SolidDataPermissionHandler dataPermissionHandler = mock(SolidDataPermissionHandler.class);
        when(dataPermissionHandler.resolveActorScope(anyLong(), anyLong())).thenReturn(ScopeResolution.ALLOW_ALL);

        UserContactAndDictSupport contactSupport = mock(UserContactAndDictSupport.class);
        when(contactSupport.resolveAndValidatePassword(anyLong(), any())).thenReturn("InitPass@2026");

        UserImportValidator validator = new UserImportValidator(quotaGuard, catalogSupport, privilegeGuard);

        SysUserExcelService excelService = mock(SysUserExcelService.class);
        when(excelService.computeHashesInParallel(anyList(), anyString())).thenAnswer(inv -> {
            List<ValidatedImportRow> validRows = inv.getArgument(0);
            List<PreparedImportUser> prepared = new ArrayList<>(validRows.size());
            for (ValidatedImportRow row : validRows) {
                prepared.add(new PreparedImportUser(row, "hashed-" + row.username()));
            }
            return prepared;
        });

        // 保留编译依赖覆盖确认
        SolidSystemProperties unusedProps = new SolidSystemProperties();
        ImportFeedbackStore unusedStore = mock(ImportFeedbackStore.class);
        UserImportSemaphoreCoordinator unusedCoord = mock(UserImportSemaphoreCoordinator.class);
        assertThat(unusedProps).isNotNull();
        assertThat(unusedStore).isNotNull();
        assertThat(unusedCoord).isNotNull();

        return new SysUserAsyncImportHandler(
                excelService,
                validator,
                persistHelper,
                catalogSupport,
                dataPermissionHandler,
                privilegeGuard,
                contactSupport
        );
    }

    private static StaticTenantCatalog emptyStaticCatalog() {
        return new StaticTenantCatalog(
                new DeptLookupIndex(Collections.emptyMap(), Collections.emptyMap()),
                Collections.emptyMap(),
                Collections.emptyMap(),
                new GenderDictionary(Set.of("0", "1", "2"), Map.of("男", "0", "女", "1", "未知", "2"),
                        Map.of("0", "男", "1", "女", "2", "未知"), "2")
        );
    }

    private static byte[] buildWorkbook(List<String> headers, List<List<String>> rows) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("用户导入");
            Row headRow = sheet.createRow(0);
            for (int c = 0; c < headers.size(); c++) {
                headRow.createCell(c).setCellValue(headers.get(c));
            }
            for (int r = 0; r < rows.size(); r++) {
                Row dataRow = sheet.createRow(r + 1);
                List<String> vals = rows.get(r);
                for (int c = 0; c < vals.size(); c++) {
                    dataRow.createCell(c).setCellValue(vals.get(c));
                }
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static final class RecordingImportContext implements SolidAsyncTaskContext {

        private final Long tenantId;
        private final byte[] sourceBytes;
        private final String sourceFilename;
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private long totalCount;
        private byte[] artifactBytes;
        private String artifactFilename;
        private AsyncTaskResultSummary summary;

        private RecordingImportContext(Long tenantId, byte[] sourceBytes, String sourceFilename) {
            this.tenantId = tenantId;
            this.sourceBytes = sourceBytes;
            this.sourceFilename = sourceFilename;
        }

        @Override
        public Long getTaskId() {
            return 20001L;
        }

        @Override
        public Long getTenantId() {
            return tenantId;
        }

        @Override
        public Long getOperatorUserId() {
            return 1L;
        }

        @Override
        public String getOperatorUsername() {
            return "admin";
        }

        @Override
        public Long getOperatorOwnerTenantId() {
            return tenantId;
        }

        @Override
        public boolean isOperatorSuperAdmin() {
            return false;
        }

        @Override
        public String getTaskCode() {
            return SysUserAsyncImportHandler.TASK_CODE;
        }

        @Override
        public String getParamsJson() {
            return "{}";
        }

        @Override
        public String getSourceObjectKey() {
            return "task-center/input/" + tenantId + "/20261215/token.xlsx";
        }

        @Override
        public String getSourceFilename() {
            return sourceFilename;
        }

        @Override
        public long getSourceFileSize() {
            return sourceBytes.length;
        }

        @Override
        public boolean isCancelled() {
            return cancelled.get();
        }

        @Override
        public void throwIfCancelled() {
            if (isCancelled()) {
                throw new ExcelCancelledException(ExcelCancelledException.Operation.IMPORT, 0L);
            }
        }

        @Override
        public void reportTotal(long totalCount) {
            this.totalCount = totalCount;
        }

        @Override
        public void reportProgress(long processedCount, long successCount, long failCount, String stageMessage) {
            // no-op
        }

        @Override
        public InputStream openSourceStream() {
            return new ByteArrayInputStream(sourceBytes);
        }

        @Override
        public void writeArtifact(String filename, String contentType, ArtifactWriter writer) throws Exception {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            writer.write(out);
            this.artifactFilename = filename;
            this.artifactBytes = out.toByteArray();
        }

        @Override
        public void setResultSummary(AsyncTaskResultSummary summary) {
            this.summary = summary;
        }
    }
}
