package io.github.atengk.solid.ext.portal.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.ext.portal.entity.ExtPortalLead;
import io.github.atengk.solid.ext.portal.entity.ExtPortalLeadLog;
import io.github.atengk.solid.ext.portal.enums.ExtPortalResultCode;
import io.github.atengk.solid.ext.portal.enums.PortalLeadActionTypeEnum;
import io.github.atengk.solid.ext.portal.enums.PortalLeadStatusEnum;
import io.github.atengk.solid.ext.portal.enums.PortalLeadTypeEnum;
import io.github.atengk.solid.ext.portal.excel.PortalLeadExportVO;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalLeadLogMapper;
import io.github.atengk.solid.ext.portal.mapper.ExtPortalLeadMapper;
import io.github.atengk.solid.ext.portal.properties.SolidExtPortalProperties;
import io.github.atengk.solid.ext.portal.request.PortalLeadFollowRequest;
import io.github.atengk.solid.ext.portal.request.PortalLeadPageQuery;
import io.github.atengk.solid.ext.portal.support.PortalAdminAccessSupport;
import io.github.atengk.solid.ext.portal.support.PortalLeadCryptoHelper;
import io.github.atengk.solid.ext.portal.vo.PortalLeadDetailVO;
import io.github.atengk.solid.ext.portal.vo.PortalLeadLogVO;
import io.github.atengk.solid.ext.portal.vo.PortalLeadPageItemVO;
import io.github.atengk.solid.ext.portal.vo.PortalRecipientOptionVO;
import io.github.atengk.solid.system.api.dto.RecipientUserDTO;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 门户管理端商机留资治理服务（脱敏列表 + 确定性加密精准检索、明文详情与只追加时间线、同租户在职员工核验与 Fesod 流式导出数据准备）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RequiredArgsConstructor
public class PortalLeadAdminService {

    private static final int DEFAULT_RECIPIENT_LIMIT = 50;
    private static final int MAX_RECIPIENT_LIMIT = 100;
    private static final int DEFAULT_EXPORT_MAX_ROWS = 10_000;

    private final ExtPortalLeadMapper leadMapper;
    private final ExtPortalLeadLogMapper leadLogMapper;
    private final PortalAdminAccessSupport accessSupport;
    private final SolidExtPortalProperties properties;
    private final ObjectProvider<RemoteRecipientService> remoteRecipientServiceProvider;

    /**
     * 分页查询当前工作租户商机留资线索（支持完整明文手机/邮箱确定性加密精确匹配，列表出参由 {@code @FieldSensitive} 动态脱敏）。
     *
     * @param query 筛选查询参数
     * @return 分页线索列表
     */
    public PageResult<PortalLeadPageItemVO> pageLeads(PortalLeadPageQuery query) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        PortalLeadPageQuery safeQuery = query != null ? query : new PortalLeadPageQuery();
        long safeCurrent = Math.max(1L, safeQuery.getCurrent());
        long safeSize = Math.min(100L, Math.max(1L, safeQuery.getSize()));

        LambdaQueryWrapper<ExtPortalLead> wrapper = buildFilterWrapper(tenantId, safeQuery, true);
        Page<ExtPortalLead> page = leadMapper.selectPage(new Page<>(safeCurrent, safeSize), wrapper);
        if (page == null || CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(safeCurrent, safeSize);
        }

        List<PortalLeadPageItemVO> records = page.getRecords().stream()
                .map(PortalLeadAdminService::toPageItemVO)
                .toList();
        return PageResult.of(records, page.getTotal(), page.getCurrent(), page.getSize(), page.getPages());
    }

    /**
     * 查询单条商机留资详情（遵循 ADR-0007 返回明文手机/邮箱与完整不可篡改跟进时间线）。
     *
     * @param leadId 留资主键
     * @return 线索详情视图
     */
    public PortalLeadDetailVO getLeadDetail(Long leadId) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        ExtPortalLead lead = requireOwnLead(tenantId, leadId);
        List<ExtPortalLeadLog> logs = leadLogMapper.selectList(
                Wrappers.<ExtPortalLeadLog>lambdaQuery()
                        .eq(ExtPortalLeadLog::getTenantId, tenantId)
                        .eq(ExtPortalLeadLog::getLeadId, lead.getId())
                        .orderByAsc(ExtPortalLeadLog::getCreateTime)
                        .orderByAsc(ExtPortalLeadLog::getId)
        );
        List<PortalLeadLogVO> logVos = logs.stream().map(PortalLeadAdminService::toLogVO).toList();
        return toDetailVO(lead, logVos);
    }

    /**
     * 跟进流转状态、指派同租户在职跟进人并只追加写入不可篡改的跟进时间线日志。
     *
     * @param leadId  留资主键
     * @param request 跟进与指派参数
     * @return 更新后的线索完整详情
     */
    @Transactional(rollbackFor = Exception.class)
    public PortalLeadDetailVO followLead(Long leadId, PortalLeadFollowRequest request) {
        PortalAdminAccessSupport.AdminActor actor = accessSupport.requireAdminActor();
        Long tenantId = actor.effectiveTenantId();
        ExtPortalLead lead = requireOwnLead(tenantId, leadId);

        boolean hasStatusChange = StringUtils.hasText(request.getStatus());
        boolean hasAssignChange = request.getAssigneeUserId() != null;
        String trimmedContent = StringUtils.hasText(request.getContent()) ? request.getContent().trim() : null;
        if (!hasStatusChange && !hasAssignChange && trimmedContent == null) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_LEAD_STATE_INVALID, "请至少填写目标状态、指派跟进人或跟进备注");
        }

        String oldStatus = lead.getStatus();
        String newStatus = oldStatus;
        if (hasStatusChange) {
            PortalLeadStatusEnum parsedStatus = PortalLeadStatusEnum.fromCode(request.getStatus());
            if (parsedStatus == null) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_LEAD_STATE_INVALID, "不支持的留资跟进状态: " + request.getStatus());
            }
            newStatus = parsedStatus.getCode();
        }

        Long newAssigneeId = lead.getAssigneeUserId();
        String newAssigneeName = lead.getAssigneeName();
        if (hasAssignChange) {
            RecipientUserDTO verifiedAssignee = requireActiveTenantRecipient(tenantId, request.getAssigneeUserId());
            newAssigneeId = verifiedAssignee.getUserId();
            newAssigneeName = StringUtils.hasText(verifiedAssignee.getNickname())
                    ? verifiedAssignee.getNickname().trim()
                    : verifiedAssignee.getUsername();
        }

        LocalDateTime now = LocalDateTime.now();
        lead.setStatus(newStatus);
        lead.setAssigneeUserId(newAssigneeId);
        lead.setAssigneeName(newAssigneeName);
        lead.setLastFollowTime(now);
        leadMapper.updateById(lead);

        // 严格只追加写入不可篡改的跟进日志
        String actionType;
        String logContent;
        if (hasStatusChange && !Objects.equals(oldStatus, newStatus)) {
            actionType = PortalLeadActionTypeEnum.STATUS_CHANGE.getCode();
            String baseText = "状态由「" + PortalLeadStatusEnum.labelOf(oldStatus) + "」变更为「"
                    + PortalLeadStatusEnum.labelOf(newStatus) + "」";
            if (hasAssignChange) {
                baseText += "，并指派给 " + newAssigneeName;
            }
            logContent = trimmedContent != null ? baseText + "：" + trimmedContent : baseText;
        } else if (hasAssignChange) {
            actionType = PortalLeadActionTypeEnum.ASSIGN.getCode();
            String baseText = "指派跟进人为 " + newAssigneeName;
            logContent = trimmedContent != null ? baseText + "：" + trimmedContent : baseText;
        } else {
            actionType = PortalLeadActionTypeEnum.FOLLOW_NOTE.getCode();
            logContent = trimmedContent;
        }

        ExtPortalLeadLog logEntry = new ExtPortalLeadLog();
        logEntry.setTenantId(tenantId);
        logEntry.setLeadId(lead.getId());
        logEntry.setActionType(actionType);
        logEntry.setFromStatus(oldStatus);
        logEntry.setToStatus(newStatus);
        logEntry.setOperatorUserId(actor.userId());
        logEntry.setOperatorName(actor.username());
        logEntry.setContent(logContent);
        leadLogMapper.insert(logEntry);

        return getLeadDetail(lead.getId());
    }

    /**
     * 批量逻辑删除商机留资记录（保留不可篡改历史审计日志表）。
     *
     * @param ids 待删除线索主键列表
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteLeads(List<Long> ids) {
        if (CollectionUtils.isEmpty(ids)) {
            return;
        }
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        for (Long id : ids) {
            if (id == null) {
                continue;
            }
            ExtPortalLead lead = requireOwnLead(tenantId, id);
            leadMapper.deleteById(lead.getId());
        }
    }

    /**
     * 经 {@link RemoteRecipientService} 查询当前工作租户在职正常员工精简选项（零直查 {@code sys_user} 表、零联系字段暴露）。
     *
     * @param keyword 可选账号或昵称关键词
     * @param limit   返回条数上限（默认 50，最大 100）
     * @return 在职员工下拉选项列表
     */
    public List<PortalRecipientOptionVO> listRecipientOptions(String keyword, int limit) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        RemoteRecipientService recipientService = remoteRecipientServiceProvider != null
                ? remoteRecipientServiceProvider.getIfAvailable()
                : null;
        if (recipientService == null) {
            return Collections.emptyList();
        }
        int safeLimit = limit <= 0 ? DEFAULT_RECIPIENT_LIMIT : Math.min(MAX_RECIPIENT_LIMIT, limit);
        List<RecipientUserDTO> users = recipientService.listActiveUserOptions(tenantId, keyword, safeLimit);
        if (CollectionUtils.isEmpty(users)) {
            return Collections.emptyList();
        }
        return users.stream()
                .map(u -> PortalRecipientOptionVO.builder()
                        .userId(u.getUserId())
                        .username(u.getUsername())
                        .nickname(u.getNickname())
                        .deptId(u.getDeptId())
                        .deptName(u.getDeptName())
                        .build())
                .toList();
    }

    /**
     * Fesod 流式导出前置校验：解析当前租户、构造筛选条件并强制校验总行数不超过硬上限（默认 10,000 行）。
     *
     * @param query 导出筛选参数
     * @return 导出上下文（归属租户与筛选参数）
     */
    public LeadExportContext prepareExportContext(PortalLeadPageQuery query) {
        Long tenantId = accessSupport.requireAdminActor().effectiveTenantId();
        PortalLeadPageQuery safeQuery = query != null ? query : new PortalLeadPageQuery();
        int maxRows = resolveExportMaxRows();
        Long totalCount = leadMapper.selectCount(buildFilterWrapper(tenantId, safeQuery, false));
        if (totalCount != null && totalCount > maxRows) {
            throw new BusinessException(
                    ExtPortalResultCode.PORTAL_LEAD_STATE_INVALID,
                    "单次同步导出留资线索行数不能超过 " + maxRows + " 行（当前匹配 " + totalCount + " 行），请缩小筛选时间范围后重试"
            );
        }
        return new LeadExportContext(tenantId, safeQuery);
    }

    /**
     * 供 Fesod {@code ExcelWebUtil.exportStreaming} 分页流式拉取导出批次数据（每行联系列由 {@code @ExcelSensitive} 透明脱敏）。
     *
     * @param context  导出上下文
     * @param pageNum  页码（从 1 开始）
     * @param pageSize 每页拉取条数
     * @return 当前批次导出视图分页结果
     */
    public PageResult<PortalLeadExportVO> pageLeadsForExport(LeadExportContext context, int pageNum, int pageSize) {
        return TenantContextHolder.runWithTenant(String.valueOf(context.tenantId()), () -> {
            LambdaQueryWrapper<ExtPortalLead> wrapper = buildFilterWrapper(context.tenantId(), context.query(), true);
            Page<ExtPortalLead> page = leadMapper.selectPage(new Page<>(pageNum, pageSize), wrapper);
            if (page == null || CollectionUtils.isEmpty(page.getRecords())) {
                return PageResult.empty(pageNum, pageSize);
            }
            List<PortalLeadExportVO> rows = page.getRecords().stream()
                    .map(PortalLeadExportVO::from)
                    .toList();
            return PageResult.of(rows, page.getTotal(), page.getCurrent(), page.getSize(), page.getPages());
        });
    }

    private RecipientUserDTO requireActiveTenantRecipient(Long tenantId, Long userId) {
        RemoteRecipientService recipientService = remoteRecipientServiceProvider != null
                ? remoteRecipientServiceProvider.getIfAvailable()
                : null;
        if (recipientService == null || userId == null || userId <= 0L) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_LEAD_ASSIGNEE_INVALID);
        }
        List<Long> activeIds = recipientService.resolveActiveUserIdsByUserIds(tenantId, List.of(userId), 1);
        if (CollectionUtils.isEmpty(activeIds) || !activeIds.contains(userId)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_LEAD_ASSIGNEE_INVALID);
        }
        List<RecipientUserDTO> users = recipientService.listUsersByIds(tenantId, List.of(userId));
        if (CollectionUtils.isEmpty(users)) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_LEAD_ASSIGNEE_INVALID);
        }
        return users.get(0);
    }

    private LambdaQueryWrapper<ExtPortalLead> buildFilterWrapper(Long tenantId, PortalLeadPageQuery query, boolean includeOrder) {
        PortalLeadStatusEnum statusEnum = null;
        if (StringUtils.hasText(query.getStatus())) {
            statusEnum = PortalLeadStatusEnum.fromCode(query.getStatus());
            if (statusEnum == null) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_LEAD_STATE_INVALID, "非法状态筛选值: " + query.getStatus());
            }
        }
        PortalLeadTypeEnum typeEnum = null;
        if (StringUtils.hasText(query.getLeadType())) {
            typeEnum = PortalLeadTypeEnum.fromCode(query.getLeadType());
            if (typeEnum == null) {
                throw new BusinessException(ExtPortalResultCode.PORTAL_LEAD_STATE_INVALID, "非法咨询类型筛选值: " + query.getLeadType());
            }
        }

        String trimmedKeyword = StringUtils.hasText(query.getKeyword()) ? query.getKeyword().trim() : null;
        String encryptedPhone = PortalLeadCryptoHelper.encryptContactForExactQuery(query.getPhone(), false);
        String encryptedEmail = PortalLeadCryptoHelper.encryptContactForExactQuery(query.getEmail(), true);

        LambdaQueryWrapper<ExtPortalLead> wrapper = Wrappers.<ExtPortalLead>lambdaQuery()
                .eq(ExtPortalLead::getTenantId, tenantId)
                .eq(statusEnum != null, ExtPortalLead::getStatus, statusEnum != null ? statusEnum.getCode() : null)
                .eq(typeEnum != null, ExtPortalLead::getLeadType, typeEnum != null ? typeEnum.getCode() : null)
                .eq(query.getAssigneeUserId() != null, ExtPortalLead::getAssigneeUserId, query.getAssigneeUserId())
                .eq(encryptedPhone != null, ExtPortalLead::getPhone, encryptedPhone)
                .eq(encryptedEmail != null, ExtPortalLead::getEmail, encryptedEmail)
                .ge(query.getCreateTimeStart() != null, ExtPortalLead::getCreateTime, query.getCreateTimeStart())
                .le(query.getCreateTimeEnd() != null, ExtPortalLead::getCreateTime, query.getCreateTimeEnd())
                .and(trimmedKeyword != null, w -> w
                        .like(ExtPortalLead::getContactName, trimmedKeyword)
                        .or()
                        .like(ExtPortalLead::getCompanyName, trimmedKeyword)
                        .or()
                        .like(ExtPortalLead::getProductSlug, trimmedKeyword));
        if (includeOrder) {
            wrapper.orderByDesc(ExtPortalLead::getCreateTime)
                    .orderByDesc(ExtPortalLead::getId);
        }
        return wrapper;
    }

    private ExtPortalLead requireOwnLead(Long tenantId, Long leadId) {
        ExtPortalLead lead = leadMapper.selectOne(
                Wrappers.<ExtPortalLead>lambdaQuery()
                        .eq(ExtPortalLead::getTenantId, tenantId)
                        .eq(ExtPortalLead::getId, leadId)
                        .last("LIMIT 1")
        );
        if (lead == null) {
            throw new BusinessException(ExtPortalResultCode.PORTAL_LEAD_STATE_INVALID, "留资线索不存在");
        }
        return lead;
    }

    private int resolveExportMaxRows() {
        if (properties != null && properties.getLead() != null && properties.getLead().getExportMaxRows() > 0) {
            return properties.getLead().getExportMaxRows();
        }
        return DEFAULT_EXPORT_MAX_ROWS;
    }

    private static PortalLeadPageItemVO toPageItemVO(ExtPortalLead lead) {
        return PortalLeadPageItemVO.builder()
                .id(lead.getId())
                .leadType(lead.getLeadType())
                .productEntryId(lead.getProductEntryId())
                .productSlug(lead.getProductSlug())
                .contactName(lead.getContactName())
                .companyName(lead.getCompanyName())
                .phone(lead.getPhone())
                .email(lead.getEmail())
                .sourcePage(lead.getSourcePage())
                .sourceLocale(lead.getSourceLocale())
                .status(lead.getStatus())
                .assigneeUserId(lead.getAssigneeUserId())
                .assigneeName(lead.getAssigneeName())
                .lastFollowTime(lead.getLastFollowTime())
                .createTime(lead.getCreateTime())
                .build();
    }

    private static PortalLeadLogVO toLogVO(ExtPortalLeadLog logRow) {
        return PortalLeadLogVO.builder()
                .id(logRow.getId())
                .actionType(logRow.getActionType())
                .fromStatus(logRow.getFromStatus())
                .toStatus(logRow.getToStatus())
                .operatorUserId(logRow.getOperatorUserId())
                .operatorName(logRow.getOperatorName())
                .content(logRow.getContent())
                .createTime(logRow.getCreateTime())
                .build();
    }

    private static PortalLeadDetailVO toDetailVO(ExtPortalLead lead, List<PortalLeadLogVO> logs) {
        return PortalLeadDetailVO.builder()
                .id(lead.getId())
                .leadType(lead.getLeadType())
                .productEntryId(lead.getProductEntryId())
                .productSlug(lead.getProductSlug())
                .contactName(lead.getContactName())
                .companyName(lead.getCompanyName())
                .phone(lead.getPhone())
                .email(lead.getEmail())
                .requirement(lead.getRequirement())
                .sourcePage(lead.getSourcePage())
                .sourceLocale(lead.getSourceLocale())
                .utmSource(lead.getUtmSource())
                .utmMedium(lead.getUtmMedium())
                .utmCampaign(lead.getUtmCampaign())
                .clientIp(lead.getClientIp())
                .status(lead.getStatus())
                .assigneeUserId(lead.getAssigneeUserId())
                .assigneeName(lead.getAssigneeName())
                .lastFollowTime(lead.getLastFollowTime())
                .createTime(lead.getCreateTime())
                .updateTime(lead.getUpdateTime())
                .logs(logs)
                .build();
    }

    /**
     * Fesod 流式导出上下文载体。
     *
     * @param tenantId 目标工作租户主键
     * @param query    经过前置校验的筛选参数
     */
    public record LeadExportContext(Long tenantId, PortalLeadPageQuery query) {
    }
}
