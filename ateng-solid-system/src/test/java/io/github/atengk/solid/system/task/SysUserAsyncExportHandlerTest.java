package io.github.atengk.solid.system.task;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.excel.exception.ExcelCancelledException;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.task.AsyncTaskCommitMode;
import io.github.atengk.solid.common.spi.task.AsyncTaskResultSummary;
import io.github.atengk.solid.common.spi.task.AsyncTaskType;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskContext;
import io.github.atengk.solid.system.entity.SysDept;
import io.github.atengk.solid.system.excel.UserExportVO;
import io.github.atengk.solid.system.mapper.SysDeptMapper;
import io.github.atengk.solid.system.request.UserExportRequest;
import io.github.atengk.solid.system.service.SysUserExcelService;
import io.github.atengk.solid.system.service.SysUserExcelService.AsyncExportPlan;
import io.github.atengk.solid.system.service.SysUserQueryService;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link SysUserAsyncExportHandler} 元数据、参数预检阻断、脱敏展示参数提取、
 * 流式脱敏导出与取消无残片单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class SysUserAsyncExportHandlerTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper().registerModule(new JavaTimeModule());

    @AfterEach
    void clearTenant() {
        TenantContextHolder.clear();
    }

    @Test
    @DisplayName("处理器元数据、超 10 万行提交期阻断及 formatDisplayParams 手机掩码与部门名称回显")
    void shouldExposeMetadataRejectOverLimitAndMaskDisplayParams() throws Exception {
        SysUserExcelService excelService = mock(SysUserExcelService.class);
        SysUserQueryService queryService = mock(SysUserQueryService.class);
        SysDeptMapper deptMapper = mock(SysDeptMapper.class);

        when(excelService.normalizeAndValidateExportRequest(any())).thenAnswer(inv -> {
            UserExportRequest req = inv.getArgument(0);
            return req != null ? req : new UserExportRequest();
        });
        when(excelService.prepareAsyncExportPlan(anyLong(), any(), eq(100_000L)))
                .thenThrow(new BusinessException(100001, "单次导出数据量（100001 条）超过上限 100000 条"));

        SysDept dept = new SysDept();
        dept.setId(101L);
        dept.setDeptName("研发一部");
        when(deptMapper.selectOne(any())).thenReturn(dept);

        SolidTenantProperties tenantProps = new SolidTenantProperties();
        tenantProps.setEnabled(false);

        SysUserAsyncExportHandler handler = new SysUserAsyncExportHandler(
                excelService, queryService, deptMapper, fixedProvider(tenantProps), OBJECT_MAPPER
        );

        assertThat(handler.getTaskCode()).isEqualTo("sys_user_export");
        assertThat(handler.getTaskType()).isEqualTo(AsyncTaskType.EXPORT);
        assertThat(handler.getCommitMode()).isEqualTo(AsyncTaskCommitMode.READ_ONLY);
        assertThat(handler.getRequiredPermission()).isEqualTo("system:user:export");
        assertThat(handler.isRerunnable()).isTrue();
        assertThat(handler.isSourceFileRequired()).isFalse();
        assertThat(handler.getMaxRows()).isEqualTo(100_000);

        // 提交期超 10 万行直接拒绝
        String rawParams = "{\"phone\":\"13812345678\",\"deptId\":101,\"status\":0}";
        assertThatThrownBy(() -> handler.normalizeAndValidateParams(rawParams))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("100000");

        // 合法范围放行规范化并校验脱敏展示参数
        when(excelService.prepareAsyncExportPlan(anyLong(), any(), eq(100_000L)))
                .thenReturn(new AsyncExportPlan(0L, new UserExportRequest(), List.of(), Map.of(), 10L));
        String normalized = handler.normalizeAndValidateParams(rawParams);
        assertThat(normalized).contains("13812345678");

        String displayJson = handler.formatDisplayParams(10L, normalized);
        JsonNode node = OBJECT_MAPPER.readTree(displayJson);
        assertThat(displayJson).doesNotContain("13812345678");
        assertThat(node.path("phone").asText()).isEqualTo("138****5678");
        assertThat(node.path("deptName").asText()).isEqualTo("研发一部");
        assertThat(node.path("status").asText()).isEqualTo("正常");
    }

    @Test
    @DisplayName("流式导出应当自动 @ExcelSensitive 脱敏并在取消时抛出 ExcelCancelledException 丢弃残片")
    void shouldExportMaskedWorkbookAndAbortCleanlyOnCancel() throws Exception {
        SysUserExcelService excelService = mock(SysUserExcelService.class);
        SysUserQueryService queryService = mock(SysUserQueryService.class);
        SysDeptMapper deptMapper = mock(SysDeptMapper.class);

        UserExportRequest req = new UserExportRequest();
        when(excelService.prepareAsyncExportPlan(eq(99L), any(), eq(100_000L)))
                .thenReturn(new AsyncExportPlan(99L, req, List.of(), Map.of("0", "男"), 2L));

        UserExportVO row1 = UserExportVO.builder()
                .id("1001").username("u_alpha").nickname("张一")
                .deptName("平台部").phone("13900001111").email("alpha@example.com")
                .genderLabel("男").statusLabel("正常").createTime("2026-12-15 08:00:00")
                .build();
        UserExportVO row2 = UserExportVO.builder()
                .id("1002").username("u_beta").nickname("李二")
                .deptName("平台部").phone("13899998888").email("beta@example.com")
                .genderLabel("男").statusLabel("正常").createTime("2026-12-15 08:01:00")
                .build();
        when(queryService.pageUsersForExport(eq(99L), any(), anyList(), eq(1), eq(500), any()))
                .thenReturn(PageResult.of(List.of(row1, row2), 2L, 1L, 500L, 1L));
        when(queryService.pageUsersForExport(eq(99L), any(), anyList(), eq(2), eq(500), any()))
                .thenReturn(PageResult.empty());

        SysUserAsyncExportHandler handler = new SysUserAsyncExportHandler(
                excelService, queryService, deptMapper, fixedProvider(new SolidTenantProperties()), OBJECT_MAPPER
        );

        RecordingExportContext ctx = new RecordingExportContext(99L, "{}");
        handler.execute(ctx);

        assertThat(ctx.totalCount).isEqualTo(2L);
        assertThat(ctx.artifactBytes).isNotEmpty();
        assertThat(ctx.summary).isNotNull();
        assertThat(ctx.summary.successCount()).isEqualTo(2L);

        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(ctx.artifactBytes))) {
            Sheet sheet = wb.getSheetAt(0);
            Row r1 = sheet.getRow(1);
            assertThat(r1.getCell(1).getStringCellValue()).isEqualTo("u_alpha");
            assertThat(r1.getCell(4).getStringCellValue()).doesNotContain("13900001111").contains("****");
            assertThat(r1.getCell(5).getStringCellValue()).doesNotContain("alpha@example.com").contains("*");
        }

        // 命中取消时：writeArtifact 捕获 ExcelCancelledException 不保留半成品
        when(queryService.pageUsersForExport(eq(99L), any(), anyList(), anyInt(), eq(500), any()))
                .thenReturn(PageResult.of(List.of(row1), 2L, 1L, 500L, 2L));
        RecordingExportContext cancelledCtx = new RecordingExportContext(99L, "{}");
        cancelledCtx.cancelled.set(true);

        assertThatThrownBy(() -> handler.execute(cancelledCtx))
                .isInstanceOf(ExcelCancelledException.class);
        assertThat(cancelledCtx.artifactBytes).isNull();
    }

    private static <T> ObjectProvider<T> fixedProvider(T value) {
        return new ObjectProvider<>() {
            @Override
            public T getObject() {
                return value;
            }

            @Override
            public T getObject(Object... args) {
                return value;
            }

            @Override
            public T getIfAvailable() {
                return value;
            }

            @Override
            public T getIfUnique() {
                return value;
            }

            @Override
            public Iterator<T> iterator() {
                return value == null ? Stream.<T>empty().iterator() : Stream.of(value).iterator();
            }
        };
    }

    private static final class RecordingExportContext implements SolidAsyncTaskContext {

        private final Long tenantId;
        private final String paramsJson;
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private long totalCount;
        private byte[] artifactBytes;
        private AsyncTaskResultSummary summary;

        private RecordingExportContext(Long tenantId, String paramsJson) {
            this.tenantId = tenantId;
            this.paramsJson = paramsJson;
        }

        @Override
        public Long getTaskId() {
            return 10001L;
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
            return "superadmin";
        }

        @Override
        public Long getOperatorOwnerTenantId() {
            return 0L;
        }

        @Override
        public boolean isOperatorSuperAdmin() {
            return true;
        }

        @Override
        public String getTaskCode() {
            return SysUserAsyncExportHandler.TASK_CODE;
        }

        @Override
        public String getParamsJson() {
            return paramsJson;
        }

        @Override
        public String getSourceObjectKey() {
            return null;
        }

        @Override
        public String getSourceFilename() {
            return null;
        }

        @Override
        public long getSourceFileSize() {
            return 0L;
        }

        @Override
        public boolean isCancelled() {
            return cancelled.get();
        }

        @Override
        public void throwIfCancelled() {
            if (isCancelled()) {
                throw new IllegalStateException("cancelled");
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
            throw new UnsupportedOperationException();
        }

        @Override
        public void writeArtifact(String filename, String contentType, ArtifactWriter writer) throws Exception {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            writer.write(out);
            this.artifactBytes = out.toByteArray();
        }

        @Override
        public void setResultSummary(AsyncTaskResultSummary summary) {
            this.summary = summary;
        }
    }
}
