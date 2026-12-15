package io.github.atengk.solid.system.task;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.DesensitizeUtil;
import io.github.atengk.boot.excel.streaming.StreamingPageExportTemplate;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.common.spi.task.AsyncTaskCommitMode;
import io.github.atengk.solid.common.spi.task.AsyncTaskResultSummary;
import io.github.atengk.solid.common.spi.task.AsyncTaskType;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskContext;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskHandler;
import io.github.atengk.solid.system.entity.SysDept;
import io.github.atengk.solid.system.excel.UserExportVO;
import io.github.atengk.solid.system.mapper.SysDeptMapper;
import io.github.atengk.solid.system.request.UserExportRequest;
import io.github.atengk.solid.system.service.SysUserExcelService;
import io.github.atengk.solid.system.service.SysUserExcelService.AsyncExportPlan;
import io.github.atengk.solid.system.service.SysUserQueryService;
import io.github.atengk.solid.system.support.SystemContextSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * 用户管理万级异步流式脱敏导出处理器（{@code sys_user_export}）。
 * <p>
 * 依托底座 {@link StreamingPageExportTemplate} 分页流式写入与 {@code @ExcelSensitive} 自动脱敏，
 * 全程零耦合任务中心内部实现及 Web 会话静态工具；在引擎按 {@code B65} 透传 {@code super_admin}
 * 权限上下文并绑定工作租户后，切观察租户导出仍可受权拉取目标租户真实数据。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Component
@RequiredArgsConstructor
public class SysUserAsyncExportHandler implements SolidAsyncTaskHandler {

    /**
     * 任务处理器全局唯一编码
     */
    public static final String TASK_CODE = "sys_user_export";

    private static final int MAX_EXPORT_ROWS = 100_000;
    private static final int EXPORT_PAGE_SIZE = 500;
    private static final int MAX_SELECTED_IDS = 1000;
    private static final int MAX_USERNAME_LEN = 64;
    private static final int MAX_PHONE_LEN = 32;
    private static final String XLSX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter FILENAME_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final DateTimeFormatter DISPLAY_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Pattern MOBILE_11_PATTERN = Pattern.compile("^1[3-9]\\d{9}$");

    private final SysUserExcelService sysUserExcelService;
    private final SysUserQueryService sysUserQueryService;
    private final SysDeptMapper sysDeptMapper;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectMapper objectMapper;

    @Override
    public String getTaskCode() {
        return TASK_CODE;
    }

    @Override
    public String getDisplayName() {
        return "用户数据异步导出";
    }

    @Override
    public AsyncTaskType getTaskType() {
        return AsyncTaskType.EXPORT;
    }

    @Override
    public AsyncTaskCommitMode getCommitMode() {
        return AsyncTaskCommitMode.READ_ONLY;
    }

    @Override
    public String getRequiredPermission() {
        return "system:user:export";
    }

    @Override
    public boolean isRerunnable() {
        return true;
    }

    @Override
    public boolean isSourceFileRequired() {
        return false;
    }

    @Override
    public int getMaxRows() {
        return MAX_EXPORT_ROWS;
    }

    @Override
    public String normalizeAndValidateParams(String rawParamsJson) {
        UserExportRequest request = deserializeExportRequest(rawParamsJson);
        validateExportConstraints(request);
        UserExportRequest normalized = sysUserExcelService.normalizeAndValidateExportRequest(request);

        // 若提交或重跑线程已具备工作租户视角，在提交前即刻预检 10 万行上限并提前阻断超限任务
        Long effectiveTenantId = resolveOptionalTenantId();
        if (effectiveTenantId != null) {
            sysUserExcelService.prepareAsyncExportPlan(effectiveTenantId, normalized, getMaxRows());
        }
        try {
            return objectMapper.writeValueAsString(normalized);
        } catch (JsonProcessingException ex) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "序列化用户异步导出参数失败", ex);
        }
    }

    @Override
    public String formatDisplayParams(Long tenantId, String normalizedParamsJson) {
        UserExportRequest req = deserializeQuietly(normalizedParamsJson);
        Map<String, Object> display = new LinkedHashMap<>();
        if (!CollectionUtils.isEmpty(req.getIds())) {
            display.put("selectedCount", req.getIds().size());
        }
        String username = SystemContextSupport.trimToNull(req.getUsername());
        if (username != null) {
            display.put("username", username);
        }
        String rawPhone = SystemContextSupport.trimToNull(req.getPhone());
        if (rawPhone != null) {
            display.put("phone", maskPhoneForDisplay(rawPhone));
        }
        if (req.getStatus() != null) {
            display.put("status", CommonStatusEnum.NORMAL.getCode().equals(req.getStatus()) ? "正常" : "停用");
        }
        if (req.getDeptId() != null && req.getDeptId() > 0L) {
            display.put("deptName", resolveDeptDisplayName(tenantId, req.getDeptId()));
        }
        if (req.getBeginTime() != null) {
            display.put("beginTime", DISPLAY_TIME_FORMATTER.format(req.getBeginTime()));
        }
        if (req.getEndTime() != null) {
            display.put("endTime", DISPLAY_TIME_FORMATTER.format(req.getEndTime()));
        }
        try {
            return objectMapper.writeValueAsString(display);
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }

    @Override
    public void execute(SolidAsyncTaskContext context) throws Exception {
        UserExportRequest rawRequest = deserializeExportRequest(context.getParamsJson());
        AsyncExportPlan plan = sysUserExcelService.prepareAsyncExportPlan(
                context.getTenantId(), rawRequest, getMaxRows()
        );
        long expectedTotal = plan.totalRows();
        context.reportTotal(expectedTotal);

        String filename = "用户数据_" + FILENAME_TIME_FORMATTER.format(LocalDateTime.now(SHANGHAI_ZONE)) + ".xlsx";
        AtomicLong exportedCounter = new AtomicLong(0L);

        context.writeArtifact(filename, XLSX_CONTENT_TYPE, out -> {
            try (StreamingPageExportTemplate<UserExportVO> template = new StreamingPageExportTemplate<>(out, UserExportVO.class)
                    .baseSheetName("用户数据")
                    .defaultPageSize(EXPORT_PAGE_SIZE)
                    .expectedTotalRows(expectedTotal)
                    .cancelledChecker(context::isCancelled)
                    .onProgressDetail((pct, written) -> context.reportProgress(
                            written, written, 0L, "正在导出用户数据（已写出 " + written + " 行）"
                    ))) {
                long written = template.exportByPage(pageNum -> sysUserQueryService.pageUsersForExport(
                        plan.tenantId(),
                        plan.request(),
                        plan.deptSubtreeIds(),
                        pageNum,
                        EXPORT_PAGE_SIZE,
                        plan.genderCodeToLabel()
                ));
                exportedCounter.set(written);
                template.finish();
            }
        });

        long totalExported = exportedCounter.get();
        context.reportProgress(totalExported, totalExported, 0L, "导出完成");
        context.setResultSummary(new AsyncTaskResultSummary(
                expectedTotal,
                totalExported,
                totalExported,
                0L,
                false,
                Collections.emptyList(),
                Map.of("sheetName", "用户数据")
        ));
    }

    private UserExportRequest deserializeExportRequest(String rawParamsJson) {
        if (!StringUtils.hasText(rawParamsJson)) {
            return new UserExportRequest();
        }
        try {
            UserExportRequest parsed = objectMapper.readValue(rawParamsJson, UserExportRequest.class);
            return parsed != null ? parsed : new UserExportRequest();
        } catch (JsonProcessingException ex) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "用户异步导出筛选参数格式不合法", ex);
        }
    }

    private UserExportRequest deserializeQuietly(String json) {
        if (!StringUtils.hasText(json)) {
            return new UserExportRequest();
        }
        try {
            UserExportRequest parsed = objectMapper.readValue(json, UserExportRequest.class);
            return parsed != null ? parsed : new UserExportRequest();
        } catch (JsonProcessingException ex) {
            return new UserExportRequest();
        }
    }

    private static void validateExportConstraints(UserExportRequest request) {
        if (request.getIds() != null) {
            if (request.getIds().size() > MAX_SELECTED_IDS) {
                throw new BusinessException(
                        CommonBizResultCode.PARAM_INVALID,
                        "单次勾选导出主键数量不能超过 " + MAX_SELECTED_IDS + " 个"
                );
            }
            for (Long id : request.getIds()) {
                if (id == null || id <= 0L) {
                    throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "导出用户主键必须为正整数");
                }
            }
        }
        if (request.getUsername() != null && request.getUsername().length() > MAX_USERNAME_LEN) {
            throw new BusinessException(
                    CommonBizResultCode.PARAM_INVALID, "关键字长度不能超过 " + MAX_USERNAME_LEN + " 个字符");
        }
        if (request.getPhone() != null && request.getPhone().length() > MAX_PHONE_LEN) {
            throw new BusinessException(
                    CommonBizResultCode.PARAM_INVALID, "手机号码长度不能超过 " + MAX_PHONE_LEN + " 个字符");
        }
        if (request.getStatus() != null
                && !CommonStatusEnum.NORMAL.getCode().equals(request.getStatus())
                && !CommonStatusEnum.DISABLED.getCode().equals(request.getStatus())) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "账号状态仅支持 0（正常）或 1（停用）");
        }
        if (request.getDeptId() != null && request.getDeptId() <= 0L) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "归属部门主键必须为正整数");
        }
        SystemContextSupport.assertValidTimeRange(request.getBeginTime(), request.getEndTime());
    }

    private Long resolveOptionalTenantId() {
        Long tenantId = TenantContextHolder.getTenantIdAsLong();
        if (tenantId != null) {
            return tenantId;
        }
        SolidTenantProperties tenantProps = tenantPropertiesProvider.getIfAvailable();
        boolean multiTenantEnabled = tenantProps != null && tenantProps.isEnabled();
        return multiTenantEnabled ? null : SolidConstants.PLATFORM_TENANT_ID;
    }

    private String resolveDeptDisplayName(Long tenantId, Long deptId) {
        Long effectiveTenantId = tenantId != null ? tenantId : SolidConstants.PLATFORM_TENANT_ID;
        SysDept dept = DataPermissionContextHolder.runWithoutPermission(() ->
                TenantContextHolder.runWithTenant(effectiveTenantId, () -> sysDeptMapper.selectOne(
                        Wrappers.<SysDept>lambdaQuery()
                                .select(SysDept::getDeptName)
                                .eq(SysDept::getTenantId, effectiveTenantId)
                                .eq(SysDept::getId, deptId)
                ))
        );
        return dept != null && StringUtils.hasText(dept.getDeptName())
                ? dept.getDeptName()
                : "部门#" + deptId;
    }

    private static String maskPhoneForDisplay(String rawPhone) {
        String trimmed = rawPhone.trim();
        if (MOBILE_11_PATTERN.matcher(trimmed).matches()) {
            return DesensitizeUtil.mobilePhone(trimmed);
        }
        if (trimmed.length() <= 4) {
            return "****";
        }
        return DesensitizeUtil.keepHeadAndTail(trimmed, 3, 2);
    }
}
