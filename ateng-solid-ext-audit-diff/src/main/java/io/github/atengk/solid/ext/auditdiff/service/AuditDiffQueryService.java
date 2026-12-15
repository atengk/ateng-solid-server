package io.github.atengk.solid.ext.auditdiff.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.mybatisplus.util.PageUtil;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.audit.AuditDiffBizTypeProvider;
import io.github.atengk.solid.ext.auditdiff.engine.AuditDiffItemAssembler;
import io.github.atengk.solid.ext.auditdiff.entity.ExtAuditDiff;
import io.github.atengk.solid.ext.auditdiff.enums.ExtAuditDiffResultCode;
import io.github.atengk.solid.ext.auditdiff.mapper.ExtAuditDiffMapper;
import io.github.atengk.solid.ext.auditdiff.properties.SolidExtAuditDiffProperties;
import io.github.atengk.solid.ext.auditdiff.request.AuditDiffPageQuery;
import io.github.atengk.solid.ext.auditdiff.vo.AuditDiffBizTypeVO;
import io.github.atengk.solid.ext.auditdiff.vo.AuditDiffDetailVO;
import io.github.atengk.solid.ext.auditdiff.vo.AuditDiffSummaryVO;
import io.github.atengk.solid.ext.auditdiff.vo.AuditDiffTraceListVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 字段级变更审计只读查询服务，严格按当前工作租户隔离提供分页检索、详情归并、按追踪号聚合及业务类型查询。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class AuditDiffQueryService {

    private static final long DEFAULT_MAX_PAGE_SIZE = 100L;
    private static final int MAX_TRACE_ID_LENGTH = 64;
    private static final char LIKE_ESCAPE_CHAR = '!';

    private final ExtAuditDiffMapper extAuditDiffMapper;
    private final SolidExtAuditDiffProperties properties;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final ObjectProvider<AuditDiffBizTypeProvider> bizTypeProviders;
    private final AuditDiffItemAssembler itemAssembler;

    /**
     * 分页检索当前工作租户的字段变更审计摘要列表（显式剔除 {@code diffItemsJson} 与 {@code extraJson} 重字段）。
     *
     * @param query 分页与筛选参数
     * @return 变更审计摘要分页结果
     */
    public PageResult<AuditDiffSummaryVO> page(AuditDiffPageQuery query) {
        Long tenantId = requireEffectiveTenantId();
        AuditDiffPageQuery safeQuery = query != null ? query : new AuditDiffPageQuery();
        assertValidTimeRange(safeQuery.getBeginTime(), safeQuery.getEndTime());

        if (safeQuery.getOperateType() != null
                && (safeQuery.getOperateType() < 0 || safeQuery.getOperateType() > 99)) {
            throw new BusinessException(ExtAuditDiffResultCode.AUDIT_DIFF_QUERY_INVALID, "操作类型编码不合法");
        }
        String bizType = trimToNull(safeQuery.getBizType());
        String bizId = trimToNull(safeQuery.getBizId());
        String traceId = trimToNull(safeQuery.getTraceId());
        if (traceId != null && !isValidTraceId(traceId)) {
            throw new BusinessException(ExtAuditDiffResultCode.AUDIT_DIFF_TRACE_ID_INVALID, "追踪标识格式不合法");
        }

        Page<ExtAuditDiff> pageRequest = PageUtil.toPage(
                safeQuery, ExtAuditDiff.class, true, DEFAULT_MAX_PAGE_SIZE
        );

        String operatorPattern = toLikeContainsPattern(safeQuery.getOperatorUserName());
        String keywordPattern = toLikeContainsPattern(safeQuery.getKeyword());

        LambdaQueryWrapper<ExtAuditDiff> wrapper = Wrappers.<ExtAuditDiff>lambdaQuery()
                .select(
                        ExtAuditDiff::getId,
                        ExtAuditDiff::getTenantId,
                        ExtAuditDiff::getTraceId,
                        ExtAuditDiff::getBizType,
                        ExtAuditDiff::getBizName,
                        ExtAuditDiff::getBizId,
                        ExtAuditDiff::getBizLabel,
                        ExtAuditDiff::getOperateType,
                        ExtAuditDiff::getOperatorUserId,
                        ExtAuditDiff::getOperatorUserName,
                        ExtAuditDiff::getOriginalUserId,
                        ExtAuditDiff::getRunAs,
                        ExtAuditDiff::getChangedCount,
                        ExtAuditDiff::getTotalChangedCount,
                        ExtAuditDiff::getTruncated,
                        ExtAuditDiff::getChangeSummary,
                        ExtAuditDiff::getOccurredAt
                )
                .eq(ExtAuditDiff::getTenantId, tenantId)
                .eq(bizType != null, ExtAuditDiff::getBizType, bizType)
                .eq(bizId != null, ExtAuditDiff::getBizId, bizId)
                .eq(safeQuery.getOperateType() != null, ExtAuditDiff::getOperateType, safeQuery.getOperateType())
                .eq(traceId != null, ExtAuditDiff::getTraceId, traceId)
                .ge(safeQuery.getBeginTime() != null, ExtAuditDiff::getOccurredAt, safeQuery.getBeginTime())
                .le(safeQuery.getEndTime() != null, ExtAuditDiff::getOccurredAt, safeQuery.getEndTime());

        if (operatorPattern != null) {
            wrapper.apply("operator_user_name LIKE {0} ESCAPE '" + LIKE_ESCAPE_CHAR + "'", operatorPattern);
        }
        if (keywordPattern != null) {
            wrapper.and(w -> w.apply("biz_label LIKE {0} ESCAPE '" + LIKE_ESCAPE_CHAR + "'", keywordPattern)
                    .or()
                    .apply("change_summary LIKE {0} ESCAPE '" + LIKE_ESCAPE_CHAR + "'", keywordPattern));
        }
        if (CollectionUtils.isEmpty(pageRequest.orders())) {
            wrapper.orderByDesc(ExtAuditDiff::getOccurredAt).orderByDesc(ExtAuditDiff::getId);
        }

        Page<ExtAuditDiff> result = TenantContextHolder.runWithTenant(
                tenantId,
                () -> extAuditDiffMapper.selectPage(pageRequest, wrapper)
        );
        return toPageResult(result, AuditDiffQueryService::toSummaryVO);
    }

    /**
     * 查询当前工作租户下的单条字段变更审计详情（执行集合芯片归并与受保护字段纵深置空）。
     *
     * @param id 变更审计主键
     * @return 变更审计完整详情
     */
    public AuditDiffDetailVO getDetail(Long id) {
        Long tenantId = requireEffectiveTenantId();
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtAuditDiffResultCode.AUDIT_DIFF_NOT_FOUND, "变更审计记录不存在或无权访问");
        }
        ExtAuditDiff entity = TenantContextHolder.runWithTenant(tenantId, () -> extAuditDiffMapper.selectOne(
                Wrappers.<ExtAuditDiff>lambdaQuery()
                        .eq(ExtAuditDiff::getTenantId, tenantId)
                        .eq(ExtAuditDiff::getId, id)
        ));
        if (entity == null) {
            throw new BusinessException(ExtAuditDiffResultCode.AUDIT_DIFF_NOT_FOUND, "变更审计记录不存在或无权访问");
        }
        return toDetailVO(entity);
    }

    /**
     * 按链路追踪标识查询当前工作租户关联的变更审计详情列表（使用 Query 传参兼容含冒号 TraceId）。
     *
     * @param rawTraceId 链路追踪标识（必填，符合安全字符集且长度不超过 64）
     * @param limit      可选返回条数上限（默认 20，夹逼在 {@code [1, maxTraceQueryLimit]}）
     * @return 聚合总数、截断状态与时间升序明细列表
     */
    public AuditDiffTraceListVO listByTrace(String rawTraceId, Integer limit) {
        Long tenantId = requireEffectiveTenantId();
        String traceId = trimToNull(rawTraceId);
        if (!isValidTraceId(traceId)) {
            throw new BusinessException(ExtAuditDiffResultCode.AUDIT_DIFF_TRACE_ID_INVALID, "追踪标识格式不合法");
        }

        int maxLimit = properties.effectiveMaxTraceQueryLimit();
        int requestedLimit = limit != null ? limit : SolidExtAuditDiffProperties.DEFAULT_TRACE_QUERY_LIMIT;
        int effectiveLimit = Math.max(1, Math.min(requestedLimit, maxLimit));

        Long totalObj = TenantContextHolder.runWithTenant(tenantId, () -> extAuditDiffMapper.selectCount(
                Wrappers.<ExtAuditDiff>lambdaQuery()
                        .eq(ExtAuditDiff::getTenantId, tenantId)
                        .eq(ExtAuditDiff::getTraceId, traceId)
        ));
        long totalCount = totalObj != null ? totalObj : 0L;
        if (totalCount == 0L) {
            return AuditDiffTraceListVO.builder()
                    .traceId(traceId)
                    .totalCount(0L)
                    .truncated(false)
                    .records(Collections.emptyList())
                    .build();
        }

        Page<ExtAuditDiff> pageResult = TenantContextHolder.runWithTenant(tenantId, () -> extAuditDiffMapper.selectPage(
                new Page<>(1, effectiveLimit, false),
                Wrappers.<ExtAuditDiff>lambdaQuery()
                        .eq(ExtAuditDiff::getTenantId, tenantId)
                        .eq(ExtAuditDiff::getTraceId, traceId)
                        .orderByAsc(ExtAuditDiff::getOccurredAt)
                        .orderByAsc(ExtAuditDiff::getId)
        ));
        List<ExtAuditDiff> rows = pageResult != null && pageResult.getRecords() != null
                ? pageResult.getRecords()
                : Collections.emptyList();
        List<AuditDiffDetailVO> records = rows.stream()
                .map(this::toDetailVO)
                .toList();

        return AuditDiffTraceListVO.builder()
                .traceId(traceId)
                .totalCount(totalCount)
                .truncated(totalCount > records.size())
                .records(records)
                .build();
    }

    /**
     * 聚合内置 10 项系统治理域与二开通过 {@link AuditDiffBizTypeProvider} 注册的全部业务类型清单。
     *
     * @return 有序业务类型下拉视图列表
     */
    public List<AuditDiffBizTypeVO> listBizTypes() {
        Map<String, String> merged = new LinkedHashMap<>();
        if (bizTypeProviders != null) {
            bizTypeProviders.orderedStream().forEach(provider -> {
                Map<String, String> items = provider.getBizTypes();
                if (items != null) {
                    items.forEach((bizType, bizName) -> {
                        if (StringUtils.hasText(bizType)) {
                            String trimmedType = bizType.trim();
                            String label = StringUtils.hasText(bizName) ? bizName.trim() : trimmedType;
                            merged.put(trimmedType, label);
                        }
                    });
                }
            });
        }
        if (merged.isEmpty()) {
            return Collections.emptyList();
        }
        List<AuditDiffBizTypeVO> result = new ArrayList<>(merged.size());
        merged.forEach((bizType, bizName) -> result.add(new AuditDiffBizTypeVO(bizType, bizName)));
        return Collections.unmodifiableList(result);
    }

    /**
     * 校验链路追踪标识是否符合 {@code TraceFilter} 安全契约（非空、长度不超过 64 且仅含 {@code [a-zA-Z0-9\-_.:]}）。
     *
     * @param traceId 链路追踪标识
     * @return 合法返回 {@code true}
     */
    public static boolean isValidTraceId(String traceId) {
        if (traceId == null || traceId.isEmpty() || traceId.length() > MAX_TRACE_ID_LENGTH) {
            return false;
        }
        for (int i = 0; i < traceId.length(); i++) {
            char c = traceId.charAt(i);
            boolean allowed = (c >= 'a' && c <= 'z')
                    || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || c == '-' || c == '_' || c == '.' || c == ':';
            if (!allowed) {
                return false;
            }
        }
        return true;
    }

    private Long requireEffectiveTenantId() {
        Long tenantId = TenantContextHolder.getTenantIdAsLong();
        if (tenantId != null) {
            return tenantId;
        }
        SolidTenantProperties tenantProps = tenantPropertiesProvider != null
                ? tenantPropertiesProvider.getIfAvailable()
                : null;
        if (tenantProps == null || !tenantProps.isEnabled()) {
            return SolidConstants.PLATFORM_TENANT_ID;
        }
        throw new BusinessException(CommonResultCode.UNAUTHORIZED, "未识别当前工作租户上下文");
    }

    private static void assertValidTimeRange(LocalDateTime beginTime, LocalDateTime endTime) {
        if (beginTime != null && endTime != null && beginTime.isAfter(endTime)) {
            throw new BusinessException(
                    ExtAuditDiffResultCode.AUDIT_DIFF_TIME_RANGE_INVALID,
                    "查询起始时间不能晚于截止时间"
            );
        }
    }

    private AuditDiffDetailVO toDetailVO(ExtAuditDiff entity) {
        return AuditDiffDetailVO.builder()
                .id(entity.getId())
                .traceId(entity.getTraceId())
                .bizType(entity.getBizType())
                .bizName(entity.getBizName())
                .bizId(entity.getBizId())
                .bizLabel(entity.getBizLabel())
                .operateType(entity.getOperateType())
                .operatorUserId(entity.getOperatorUserId())
                .operatorUserName(entity.getOperatorUserName())
                .originalUserId(entity.getOriginalUserId())
                .runAs(Integer.valueOf(1).equals(entity.getRunAs()))
                .changedCount(entity.getChangedCount())
                .totalChangedCount(entity.getTotalChangedCount())
                .truncated(Integer.valueOf(1).equals(entity.getTruncated()))
                .changeSummary(entity.getChangeSummary())
                .occurredAt(entity.getOccurredAt())
                .items(itemAssembler.parseAndAssemble(entity.getDiffItemsJson()))
                .extra(itemAssembler.parseExtra(entity.getExtraJson()))
                .build();
    }

    private static AuditDiffSummaryVO toSummaryVO(ExtAuditDiff entity) {
        return AuditDiffSummaryVO.builder()
                .id(entity.getId())
                .traceId(entity.getTraceId())
                .bizType(entity.getBizType())
                .bizName(entity.getBizName())
                .bizId(entity.getBizId())
                .bizLabel(entity.getBizLabel())
                .operateType(entity.getOperateType())
                .operatorUserId(entity.getOperatorUserId())
                .operatorUserName(entity.getOperatorUserName())
                .originalUserId(entity.getOriginalUserId())
                .runAs(Integer.valueOf(1).equals(entity.getRunAs()))
                .changedCount(entity.getChangedCount())
                .totalChangedCount(entity.getTotalChangedCount())
                .truncated(Integer.valueOf(1).equals(entity.getTruncated()))
                .changeSummary(entity.getChangeSummary())
                .occurredAt(entity.getOccurredAt())
                .build();
    }

    private static PageResult<AuditDiffSummaryVO> toPageResult(
            Page<ExtAuditDiff> page,
            java.util.function.Function<ExtAuditDiff, AuditDiffSummaryVO> mapper
    ) {
        if (page == null) {
            return PageResult.empty();
        }
        List<ExtAuditDiff> source = page.getRecords();
        List<AuditDiffSummaryVO> mapped = CollectionUtils.isEmpty(source)
                ? Collections.emptyList()
                : source.stream().map(mapper).toList();
        return PageResult.of(mapped, page.getTotal(), page.getCurrent(), page.getSize(), page.getPages());
    }

    private static String trimToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        return value.trim();
    }

    private static String toLikeContainsPattern(String raw) {
        String trimmed = trimToNull(raw);
        if (trimmed == null) {
            return null;
        }
        StringBuilder sb = new StringBuilder(trimmed.length() + 4);
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch == LIKE_ESCAPE_CHAR || ch == '%' || ch == '_') {
                sb.append(LIKE_ESCAPE_CHAR);
            }
            sb.append(ch);
        }
        return "%" + sb + "%";
    }
}
