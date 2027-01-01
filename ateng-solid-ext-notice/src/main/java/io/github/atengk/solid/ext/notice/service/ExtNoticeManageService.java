package io.github.atengk.solid.ext.notice.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.mybatisplus.util.PageUtil;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.common.spi.notice.NoticeSendCommand;
import io.github.atengk.solid.common.spi.notice.NoticeSendService;
import io.github.atengk.solid.ext.notice.entity.ExtNotice;
import io.github.atengk.solid.ext.notice.entity.ExtNoticeReceipt;
import io.github.atengk.solid.ext.notice.enums.ExtNoticeResultCode;
import io.github.atengk.solid.ext.notice.enums.NoticeLevelEnum;
import io.github.atengk.solid.ext.notice.enums.NoticeStatusEnum;
import io.github.atengk.solid.ext.notice.enums.NoticeTargetTypeEnum;
import io.github.atengk.solid.ext.notice.enums.NoticeTypeEnum;
import io.github.atengk.solid.ext.notice.mapper.ExtNoticeMapper;
import io.github.atengk.solid.ext.notice.mapper.ExtNoticeReceiptMapper;
import io.github.atengk.solid.ext.notice.properties.SolidExtNoticeProperties;
import io.github.atengk.solid.ext.notice.request.NoticePageQueryRequest;
import io.github.atengk.solid.ext.notice.request.NoticePublishRequest;
import io.github.atengk.solid.ext.notice.request.NoticeReceiptQueryRequest;
import io.github.atengk.solid.ext.notice.request.NoticeSaveRequest;
import io.github.atengk.solid.ext.notice.spi.NoticeChannelSender;
import io.github.atengk.solid.ext.notice.spi.NoticeDispatchContext;
import io.github.atengk.solid.ext.notice.support.ExtNoticeContextSupport;
import io.github.atengk.solid.ext.notice.support.ExtNoticeReceiptBatchWriter;
import io.github.atengk.solid.ext.notice.vo.ExtNoticeVO;
import io.github.atengk.solid.ext.notice.vo.NoticeReceiptVO;
import io.github.atengk.solid.system.api.dto.RecipientDeptOptionDTO;
import io.github.atengk.solid.system.api.dto.RecipientRoleOptionDTO;
import io.github.atengk.solid.system.api.dto.RecipientUserDTO;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.task.TaskExecutor;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 通知公告与站内信管理生命周期、只读目标选择器、定时触发 CAS 与内部发信核心服务。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Slf4j
@RequiredArgsConstructor
public class ExtNoticeManageService implements NoticeSendService {

    private static final String ACTION_DRAFT = "DRAFT";
    private static final String ACTION_PUBLISH = "PUBLISH";
    private static final String ACTION_SCHEDULE = "SCHEDULE";
    private static final int DEFAULT_USER_OPTION_LIMIT = 50;
    private static final int MAX_USER_OPTION_LIMIT = 100;

    private final ExtNoticeMapper extNoticeMapper;
    private final ExtNoticeReceiptMapper extNoticeReceiptMapper;
    private final ExtNoticeReceiptBatchWriter receiptBatchWriter;
    private final SolidExtNoticeProperties noticeProperties;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final RemoteRecipientService remoteRecipientService;
    private final ObjectProvider<NoticeChannelSender> noticeChannelSendersProvider;
    private final TaskExecutor extNoticeAsyncExecutor;

    /**
     * 分页检索当前工作租户下的通知公告记录（含实时已读统计）。
     *
     * @param query 分页与筛选参数
     * @return 通知分页视图结果
     */
    public PageResult<ExtNoticeVO> pageNotices(NoticePageQueryRequest query) {
        Long tenantId = requireTenantId();
        NoticePageQueryRequest safeQuery = query != null ? query : new NoticePageQueryRequest();
        ExtNoticeContextSupport.assertValidTimeRange(safeQuery.getBeginTime(), safeQuery.getEndTime());

        String noticeType = ExtNoticeContextSupport.normalizeOptionalNoticeType(safeQuery.getNoticeType());
        String level = ExtNoticeContextSupport.normalizeOptionalLevel(safeQuery.getLevel());
        String status = ExtNoticeContextSupport.normalizeOptionalStatus(safeQuery.getStatus());
        String targetType = ExtNoticeContextSupport.normalizeOptionalTargetType(safeQuery.getTargetType());

        Page<ExtNotice> pageRequest = PageUtil.toPage(
                safeQuery, ExtNotice.class, true, ExtNoticeContextSupport.DEFAULT_MAX_PAGE_SIZE
        );
        LambdaQueryWrapper<ExtNotice> wrapper = Wrappers.<ExtNotice>lambdaQuery()
                .eq(ExtNotice::getTenantId, tenantId)
                .eq(noticeType != null, ExtNotice::getNoticeType, noticeType)
                .eq(level != null, ExtNotice::getLevel, level)
                .eq(status != null, ExtNotice::getStatus, status)
                .eq(targetType != null, ExtNotice::getTargetType, targetType)
                .ge(safeQuery.getBeginTime() != null, ExtNotice::getCreateTime, safeQuery.getBeginTime())
                .le(safeQuery.getEndTime() != null, ExtNotice::getCreateTime, safeQuery.getEndTime());
        ExtNoticeContextSupport.applyContainsLike(wrapper, ExtNotice::getTitle, safeQuery.getTitle());
        wrapper.orderByDesc(ExtNotice::getCreateTime, ExtNotice::getId);

        Page<ExtNotice> pageResult = TenantContextHolder.runWithTenant(tenantId,
                () -> extNoticeMapper.selectPage(pageRequest, wrapper));
        List<ExtNotice> records = pageResult.getRecords();
        if (CollectionUtils.isEmpty(records)) {
            return ExtNoticeContextSupport.toPageResult(pageResult, entity -> toVO(entity, 0L, Collections.emptyList()));
        }

        List<Long> noticeIds = records.stream().map(ExtNotice::getId).toList();
        Map<Long, Long> readCountMap = countReadByNoticeIds(tenantId, noticeIds);
        return ExtNoticeContextSupport.toPageResult(
                pageResult,
                entity -> toVO(entity, readCountMap.getOrDefault(entity.getId(), 0L), Collections.emptyList())
        );
    }

    /**
     * 查询单条通知管理端详情（包含定向目标名称回显与实时已读统计）。
     *
     * @param id 通知主键
     * @return 通知详情视图
     */
    public ExtNoticeVO getNoticeDetail(Long id) {
        Long tenantId = requireTenantId();
        ExtNotice notice = requireNoticeInTenant(tenantId, id);
        long readCount = countReadSingleNotice(tenantId, id);
        List<Long> targetIds = ExtNoticeContextSupport.parseSerializedTargetIds(notice.getTargetIds());
        NoticeTargetTypeEnum targetType = ExtNoticeContextSupport.requireTargetType(notice.getTargetType());
        List<String> targetNames = resolveTargetDisplayNames(tenantId, targetType, targetIds);
        return toVO(notice, readCount, targetNames);
    }

    /**
     * 新建通知记录（支持直接保存草稿、立即发布或提交定时发布）。
     *
     * @param request 保存请求体
     * @return 新建通知主键
     */
    @Transactional(rollbackFor = Exception.class)
    public Long createNotice(NoticeSaveRequest request) {
        Long tenantId = requireTenantId();
        NormalizedNoticeInput input = validateAndNormalizeSaveInput(request);
        LocalDateTime now = nowSeconds();

        ExtNotice notice = new ExtNotice();
        notice.setTenantId(tenantId);
        notice.setTitle(input.title());
        notice.setContent(input.content());
        notice.setNoticeType(input.noticeType().getCode());
        notice.setLevel(input.level().getCode());
        notice.setTargetType(input.targetType().getCode());
        notice.setTargetIds(ExtNoticeContextSupport.serializeTargetIds(input.targetIds()));
        notice.setBizUrl(input.bizUrl());

        List<Long> resolvedRecipients = Collections.emptyList();
        if (ACTION_PUBLISH.equals(input.action())) {
            resolvedRecipients = resolveTargetRecipientsOrThrow(tenantId, input.targetType(), input.targetIds());
            ExtNoticeContextSupport.OperatorSnapshot operator =
                    ExtNoticeContextSupport.resolveOperatorSnapshot(null, null);
            notice.setStatus(NoticeStatusEnum.PUBLISHED.getCode());
            notice.setPublishTime(now);
            notice.setSnapshotRecipientCount(
                    input.targetType() == NoticeTargetTypeEnum.ALL ? 0 : resolvedRecipients.size()
            );
            notice.setFailReason(null);
            notice.setPublishUserId(operator.userId());
            notice.setPublishUserName(operator.userName());
        } else if (ACTION_SCHEDULE.equals(input.action())) {
            LocalDateTime scheduleTime = requireFuturePublishTime(input.publishTime(), now);
            if (input.targetType() != NoticeTargetTypeEnum.ALL) {
                resolveTargetRecipientsOrThrow(tenantId, input.targetType(), input.targetIds());
            }
            notice.setStatus(NoticeStatusEnum.SCHEDULED.getCode());
            notice.setPublishTime(scheduleTime);
            notice.setSnapshotRecipientCount(0);
            notice.setFailReason(null);
        } else {
            notice.setStatus(NoticeStatusEnum.DRAFT.getCode());
            notice.setPublishTime(null);
            notice.setSnapshotRecipientCount(0);
            notice.setFailReason(null);
        }

        TenantContextHolder.runWithTenant(tenantId, () -> extNoticeMapper.insert(notice));

        if (ACTION_PUBLISH.equals(input.action())) {
            scheduleAfterCommitDispatch(tenantId, notice, resolvedRecipients);
        }
        return notice.getId();
    }

    /**
     * 修改草稿或待发布定时记录，并按请求切换目标状态。
     *
     * @param id      通知主键
     * @param request 编辑请求体
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateNotice(Long id, NoticeSaveRequest request) {
        Long tenantId = requireTenantId();
        ExtNotice existing = requireNoticeInTenant(tenantId, id);
        if (!NoticeStatusEnum.DRAFT.getCode().equals(existing.getStatus())
                && !NoticeStatusEnum.SCHEDULED.getCode().equals(existing.getStatus())) {
            throw new BusinessException(
                    ExtNoticeResultCode.NOTICE_STATUS_NOT_ALLOWED,
                    "仅草稿或待发布状态的通知允许修改"
            );
        }

        NormalizedNoticeInput input = validateAndNormalizeSaveInput(request);
        LocalDateTime now = nowSeconds();

        String targetStatus;
        LocalDateTime nextPublishTime;
        Integer snapshotCount = 0;
        Long publishUserId = existing.getPublishUserId();
        String publishUserName = existing.getPublishUserName();
        List<Long> resolvedRecipients = Collections.emptyList();

        if (ACTION_PUBLISH.equals(input.action())) {
            resolvedRecipients = resolveTargetRecipientsOrThrow(tenantId, input.targetType(), input.targetIds());
            ExtNoticeContextSupport.OperatorSnapshot operator =
                    ExtNoticeContextSupport.resolveOperatorSnapshot(null, null);
            targetStatus = NoticeStatusEnum.PUBLISHED.getCode();
            nextPublishTime = now;
            snapshotCount = input.targetType() == NoticeTargetTypeEnum.ALL ? 0 : resolvedRecipients.size();
            publishUserId = operator.userId();
            publishUserName = operator.userName();
        } else if (ACTION_SCHEDULE.equals(input.action())) {
            nextPublishTime = requireFuturePublishTime(input.publishTime(), now);
            if (input.targetType() != NoticeTargetTypeEnum.ALL) {
                resolveTargetRecipientsOrThrow(tenantId, input.targetType(), input.targetIds());
            }
            targetStatus = NoticeStatusEnum.SCHEDULED.getCode();
        } else {
            targetStatus = NoticeStatusEnum.DRAFT.getCode();
            nextPublishTime = null;
        }

        String serializedTargetIds = ExtNoticeContextSupport.serializeTargetIds(input.targetIds());
        String finalPublishUserName = publishUserName;
        Long finalPublishUserId = publishUserId;
        Integer finalSnapshotCount = snapshotCount;
        int updated = TenantContextHolder.runWithTenant(tenantId, () -> extNoticeMapper.update(
                null,
                Wrappers.<ExtNotice>lambdaUpdate()
                        .eq(ExtNotice::getTenantId, tenantId)
                        .eq(ExtNotice::getId, id)
                        .in(ExtNotice::getStatus,
                                List.of(NoticeStatusEnum.DRAFT.getCode(), NoticeStatusEnum.SCHEDULED.getCode()))
                        .set(ExtNotice::getTitle, input.title())
                        .set(ExtNotice::getContent, input.content())
                        .set(ExtNotice::getNoticeType, input.noticeType().getCode())
                        .set(ExtNotice::getLevel, input.level().getCode())
                        .set(ExtNotice::getTargetType, input.targetType().getCode())
                        .set(ExtNotice::getTargetIds, serializedTargetIds)
                        .set(ExtNotice::getBizUrl, input.bizUrl())
                        .set(ExtNotice::getStatus, targetStatus)
                        .set(ExtNotice::getPublishTime, nextPublishTime)
                        .set(ExtNotice::getSnapshotRecipientCount, finalSnapshotCount)
                        .set(ExtNotice::getFailReason, null)
                        .set(ExtNotice::getPublishUserId, finalPublishUserId)
                        .set(ExtNotice::getPublishUserName, finalPublishUserName)
        ));
        if (updated <= 0) {
            throw new BusinessException(ExtNoticeResultCode.NOTICE_STATUS_NOT_ALLOWED);
        }

        if (ACTION_PUBLISH.equals(input.action())) {
            ExtNotice snapshotNotice = new ExtNotice();
            snapshotNotice.setId(id);
            snapshotNotice.setTenantId(tenantId);
            snapshotNotice.setTitle(input.title());
            snapshotNotice.setNoticeType(input.noticeType().getCode());
            snapshotNotice.setLevel(input.level().getCode());
            snapshotNotice.setTargetType(input.targetType().getCode());
            snapshotNotice.setBizUrl(input.bizUrl());
            snapshotNotice.setPublishTime(nextPublishTime);
            scheduleAfterCommitDispatch(tenantId, snapshotNotice, resolvedRecipients);
        }
    }

    /**
     * 将草稿立即发布或提交为定时发布。
     *
     * @param id      通知主键
     * @param request 发布参数（为空则立即发布；传入未来时间则进入定时队列）
     */
    @Transactional(rollbackFor = Exception.class)
    public void publishNotice(Long id, NoticePublishRequest request) {
        Long tenantId = requireTenantId();
        ExtNotice notice = requireNoticeInTenant(tenantId, id);
        if (!NoticeStatusEnum.DRAFT.getCode().equals(notice.getStatus())) {
            throw new BusinessException(
                    ExtNoticeResultCode.NOTICE_STATUS_NOT_ALLOWED,
                    "仅草稿状态的通知允许提交发布或定时"
            );
        }

        NoticeTargetTypeEnum targetType = ExtNoticeContextSupport.requireTargetType(notice.getTargetType());
        List<Long> targetIds = ExtNoticeContextSupport.parseSerializedTargetIds(notice.getTargetIds());
        LocalDateTime now = nowSeconds();
        LocalDateTime requestedTime = request != null ? request.getPublishTime() : null;

        if (requestedTime != null) {
            LocalDateTime scheduleTime = requireFuturePublishTime(requestedTime, now);
            if (targetType != NoticeTargetTypeEnum.ALL) {
                resolveTargetRecipientsOrThrow(tenantId, targetType, targetIds);
            }
            int updated = TenantContextHolder.runWithTenant(tenantId, () -> extNoticeMapper.update(
                    null,
                    Wrappers.<ExtNotice>lambdaUpdate()
                            .eq(ExtNotice::getTenantId, tenantId)
                            .eq(ExtNotice::getId, id)
                            .eq(ExtNotice::getStatus, NoticeStatusEnum.DRAFT.getCode())
                            .set(ExtNotice::getStatus, NoticeStatusEnum.SCHEDULED.getCode())
                            .set(ExtNotice::getPublishTime, scheduleTime)
                            .set(ExtNotice::getFailReason, null)
            ));
            if (updated <= 0) {
                throw new BusinessException(ExtNoticeResultCode.NOTICE_STATUS_NOT_ALLOWED);
            }
            return;
        }

        List<Long> recipients = resolveTargetRecipientsOrThrow(tenantId, targetType, targetIds);
        int snapshotCount = targetType == NoticeTargetTypeEnum.ALL ? 0 : recipients.size();
        ExtNoticeContextSupport.OperatorSnapshot operator =
                ExtNoticeContextSupport.resolveOperatorSnapshot(null, null);

        int updated = TenantContextHolder.runWithTenant(tenantId, () -> extNoticeMapper.update(
                null,
                Wrappers.<ExtNotice>lambdaUpdate()
                        .eq(ExtNotice::getTenantId, tenantId)
                        .eq(ExtNotice::getId, id)
                        .eq(ExtNotice::getStatus, NoticeStatusEnum.DRAFT.getCode())
                        .set(ExtNotice::getStatus, NoticeStatusEnum.PUBLISHED.getCode())
                        .set(ExtNotice::getPublishTime, now)
                        .set(ExtNotice::getSnapshotRecipientCount, snapshotCount)
                        .set(ExtNotice::getFailReason, null)
                        .set(ExtNotice::getPublishUserId, operator.userId())
                        .set(ExtNotice::getPublishUserName, operator.userName())
        ));
        if (updated <= 0) {
            throw new BusinessException(ExtNoticeResultCode.NOTICE_STATUS_NOT_ALLOWED);
        }

        notice.setStatus(NoticeStatusEnum.PUBLISHED.getCode());
        notice.setPublishTime(now);
        scheduleAfterCommitDispatch(tenantId, notice, recipients);
    }

    /**
     * 将待发布定时通知退回草稿。
     *
     * @param id 通知主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void cancelSchedule(Long id) {
        Long tenantId = requireTenantId();
        ExtNotice notice = requireNoticeInTenant(tenantId, id);
        if (!NoticeStatusEnum.SCHEDULED.getCode().equals(notice.getStatus())) {
            throw new BusinessException(
                    ExtNoticeResultCode.NOTICE_STATUS_NOT_ALLOWED,
                    "仅待发布定时状态的通知允许取消定时并退回草稿"
            );
        }
        int updated = TenantContextHolder.runWithTenant(tenantId, () -> extNoticeMapper.update(
                null,
                Wrappers.<ExtNotice>lambdaUpdate()
                        .eq(ExtNotice::getTenantId, tenantId)
                        .eq(ExtNotice::getId, id)
                        .eq(ExtNotice::getStatus, NoticeStatusEnum.SCHEDULED.getCode())
                        .set(ExtNotice::getStatus, NoticeStatusEnum.DRAFT.getCode())
                        .set(ExtNotice::getPublishTime, null)
        ));
        if (updated <= 0) {
            throw new BusinessException(ExtNoticeResultCode.NOTICE_STATUS_NOT_ALLOWED);
        }
    }

    /**
     * 不可逆撤回已发布通知，使其立即对全员收件箱与未读数隐身。
     *
     * @param id 通知主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void revokeNotice(Long id) {
        Long tenantId = requireTenantId();
        ExtNotice notice = requireNoticeInTenant(tenantId, id);
        if (!NoticeStatusEnum.PUBLISHED.getCode().equals(notice.getStatus())) {
            throw new BusinessException(
                    ExtNoticeResultCode.NOTICE_STATUS_NOT_ALLOWED,
                    "仅已发布状态的通知允许撤回"
            );
        }
        LocalDateTime now = nowSeconds();
        int updated = TenantContextHolder.runWithTenant(tenantId, () -> extNoticeMapper.update(
                null,
                Wrappers.<ExtNotice>lambdaUpdate()
                        .eq(ExtNotice::getTenantId, tenantId)
                        .eq(ExtNotice::getId, id)
                        .eq(ExtNotice::getStatus, NoticeStatusEnum.PUBLISHED.getCode())
                        .set(ExtNotice::getStatus, NoticeStatusEnum.REVOKED.getCode())
                        .set(ExtNotice::getRevokeTime, now)
        ));
        if (updated <= 0) {
            throw new BusinessException(ExtNoticeResultCode.NOTICE_STATUS_NOT_ALLOWED);
        }
    }

    /**
     * 批量逻辑删除通知记录（Fail-Fast 仅允许删除草稿与已撤回状态）。
     *
     * @param ids 逗号分隔通知主键串
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteNotices(String ids) {
        Long tenantId = requireTenantId();
        List<Long> idList = ExtNoticeContextSupport.parseBatchDeleteIds(ids, noticeProperties.getBatchDeleteMaxSize());

        List<ExtNotice> matched = TenantContextHolder.runWithTenant(tenantId, () -> extNoticeMapper.selectList(
                Wrappers.<ExtNotice>lambdaQuery()
                        .eq(ExtNotice::getTenantId, tenantId)
                        .in(ExtNotice::getId, idList)
        ));
        if (matched.size() != idList.size()) {
            throw new BusinessException(ExtNoticeResultCode.NOTICE_NOT_FOUND, "部分通知记录不存在或无权删除");
        }
        for (ExtNotice item : matched) {
            if (!NoticeStatusEnum.DRAFT.getCode().equals(item.getStatus())
                    && !NoticeStatusEnum.REVOKED.getCode().equals(item.getStatus())) {
                throw new BusinessException(ExtNoticeResultCode.NOTICE_DELETE_STATUS_FORBIDDEN);
            }
        }

        int deleted = TenantContextHolder.runWithTenant(tenantId, () -> extNoticeMapper.delete(
                Wrappers.<ExtNotice>lambdaQuery()
                        .eq(ExtNotice::getTenantId, tenantId)
                        .in(ExtNotice::getId, idList)
                        .in(ExtNotice::getStatus,
                                List.of(NoticeStatusEnum.DRAFT.getCode(), NoticeStatusEnum.REVOKED.getCode()))
        ));
        if (deleted != idList.size()) {
            throw new BusinessException(ExtNoticeResultCode.NOTICE_DELETE_STATUS_FORBIDDEN);
        }
    }

    /**
     * 分页查询指定通知的阅读回执明细（定向通知展示全量可筛选；全员公告仅展示已读回执）。
     *
     * @param id    通知主键
     * @param query 分页与已读筛选参数
     * @return 回执明细分页视图
     */
    public PageResult<NoticeReceiptVO> pageNoticeReceipts(Long id, NoticeReceiptQueryRequest query) {
        Long tenantId = requireTenantId();
        ExtNotice notice = requireNoticeInTenant(tenantId, id);
        NoticeReceiptQueryRequest safeQuery = query != null ? query : new NoticeReceiptQueryRequest();
        Integer isReadFilter = safeQuery.getIsRead();
        if (isReadFilter != null && isReadFilter != 0 && isReadFilter != 1) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "已读筛选值仅支持 0 或 1");
        }

        NoticeTargetTypeEnum targetType = ExtNoticeContextSupport.requireTargetType(notice.getTargetType());
        if (targetType == NoticeTargetTypeEnum.ALL) {
            if (isReadFilter != null && isReadFilter == 0) {
                return PageResult.empty();
            }
            isReadFilter = 1;
        }

        Integer effectiveReadFilter = isReadFilter;
        Page<ExtNoticeReceipt> pageRequest = PageUtil.toPage(
                safeQuery, ExtNoticeReceipt.class, true, ExtNoticeContextSupport.DEFAULT_MAX_PAGE_SIZE
        );
        LambdaQueryWrapper<ExtNoticeReceipt> wrapper = Wrappers.<ExtNoticeReceipt>lambdaQuery()
                .eq(ExtNoticeReceipt::getTenantId, tenantId)
                .eq(ExtNoticeReceipt::getNoticeId, id)
                .eq(effectiveReadFilter != null, ExtNoticeReceipt::getIsRead, effectiveReadFilter)
                .orderByDesc(ExtNoticeReceipt::getIsRead, ExtNoticeReceipt::getReadTime)
                .orderByAsc(ExtNoticeReceipt::getId);

        Page<ExtNoticeReceipt> pageResult = TenantContextHolder.runWithTenant(tenantId,
                () -> extNoticeReceiptMapper.selectPage(pageRequest, wrapper));
        List<ExtNoticeReceipt> records = pageResult.getRecords();
        if (CollectionUtils.isEmpty(records)) {
            return ExtNoticeContextSupport.toPageResult(pageResult, receipt -> toReceiptVO(receipt, null));
        }

        List<Long> userIds = records.stream().map(ExtNoticeReceipt::getUserId).distinct().toList();
        Map<Long, RecipientUserDTO> userMap = loadUserSummaryMap(tenantId, userIds);
        return ExtNoticeContextSupport.toPageResult(
                pageResult,
                receipt -> toReceiptVO(receipt, userMap.get(receipt.getUserId()))
        );
    }

    /**
     * 只读目标选择器：查询当前工作租户正常在用的部门树。
     *
     * @return 部门树选项列表
     */
    public List<RecipientDeptOptionDTO> listTargetDepts() {
        Long tenantId = requireTenantId();
        List<RecipientDeptOptionDTO> result = remoteRecipientService.listActiveDeptOptions(tenantId);
        return result != null ? result : Collections.emptyList();
    }

    /**
     * 只读目标选择器：查询当前工作租户正常在用的角色列表。
     *
     * @return 角色选项列表
     */
    public List<RecipientRoleOptionDTO> listTargetRoles() {
        Long tenantId = requireTenantId();
        List<RecipientRoleOptionDTO> result = remoteRecipientService.listActiveRoleOptions(tenantId);
        return result != null ? result : Collections.emptyList();
    }

    /**
     * 只读目标选择器：按关键字搜索当前工作租户正常在职用户非敏感摘要列表。
     *
     * @param keyword 账号或昵称模糊关键字（可空）
     * @param limit   返回数量上限（默认 50，最大 100）
     * @return 非敏感用户展示选项列表
     */
    public List<RecipientUserDTO> listTargetUsers(String keyword, Integer limit) {
        Long tenantId = requireTenantId();
        int safeLimit = limit == null
                ? DEFAULT_USER_OPTION_LIMIT
                : Math.min(Math.max(1, limit), MAX_USER_OPTION_LIMIT);
        List<RecipientUserDTO> result = remoteRecipientService.listActiveUserOptions(
                tenantId, ExtNoticeContextSupport.trimToNull(keyword), safeLimit
        );
        return result != null ? result : Collections.emptyList();
    }

    /**
     * 供定时扫描任务调用的跨租户单条到期触发 CAS 处理（切至目标记录所属租户实时解析人群）。
     *
     * @param candidate 到期候选待发布记录
     */
    @Transactional(rollbackFor = Exception.class)
    public void processDueScheduledNotice(ExtNotice candidate) {
        if (candidate == null || candidate.getId() == null || candidate.getTenantId() == null) {
            return;
        }
        Long tenantId = candidate.getTenantId();
        Long noticeId = candidate.getId();

        TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtNotice current = extNoticeMapper.selectOne(
                    Wrappers.<ExtNotice>lambdaQuery()
                            .eq(ExtNotice::getTenantId, tenantId)
                            .eq(ExtNotice::getId, noticeId)
            );
            if (current == null || !NoticeStatusEnum.SCHEDULED.getCode().equals(current.getStatus())) {
                return;
            }

            NoticeTargetTypeEnum targetType = ExtNoticeContextSupport.requireTargetType(current.getTargetType());
            List<Long> targetIds = ExtNoticeContextSupport.parseSerializedTargetIds(current.getTargetIds());
            LocalDateTime now = nowSeconds();

            int maxUsers = noticeProperties.getMaxTargetUsers();
            List<Long> recipients = resolveTargetRecipientsBounded(tenantId, targetType, targetIds, maxUsers + 1);
            if (targetType != NoticeTargetTypeEnum.ALL && recipients.size() > maxUsers) {
                String reason = "定时发布触发时实际目标接收人数超过系统上限 " + maxUsers + " 人，已自动退回草稿";
                extNoticeMapper.update(
                        null,
                        Wrappers.<ExtNotice>lambdaUpdate()
                                .eq(ExtNotice::getTenantId, tenantId)
                                .eq(ExtNotice::getId, noticeId)
                                .eq(ExtNotice::getStatus, NoticeStatusEnum.SCHEDULED.getCode())
                                .set(ExtNotice::getStatus, NoticeStatusEnum.DRAFT.getCode())
                                .set(ExtNotice::getPublishTime, null)
                                .set(ExtNotice::getFailReason, reason)
                );
                log.warn("通知定时触发因人数超限退回草稿 [tenantId={}, noticeId={}, limit={}]", tenantId, noticeId, maxUsers);
                return;
            }

            int snapshotCount = targetType == NoticeTargetTypeEnum.ALL ? 0 : recipients.size();
            ExtNoticeContextSupport.OperatorSnapshot operator = ExtNoticeContextSupport.resolveOperatorSnapshot(
                    current.getPublishUserId(), current.getPublishUserName()
            );
            int updated = extNoticeMapper.update(
                    null,
                    Wrappers.<ExtNotice>lambdaUpdate()
                            .eq(ExtNotice::getTenantId, tenantId)
                            .eq(ExtNotice::getId, noticeId)
                            .eq(ExtNotice::getStatus, NoticeStatusEnum.SCHEDULED.getCode())
                            .set(ExtNotice::getStatus, NoticeStatusEnum.PUBLISHED.getCode())
                            .set(ExtNotice::getPublishTime, now)
                            .set(ExtNotice::getSnapshotRecipientCount, snapshotCount)
                            .set(ExtNotice::getFailReason, null)
                            .set(ExtNotice::getPublishUserId, operator.userId())
                            .set(ExtNotice::getPublishUserName, operator.userName())
            );
            if (updated > 0) {
                current.setStatus(NoticeStatusEnum.PUBLISHED.getCode());
                current.setPublishTime(now);
                scheduleAfterCommitDispatch(tenantId, current, recipients);
            }
        });
    }

    /**
     * 指示站内通知发送服务已随着 {@code ext-notice} 启用而就绪。
     *
     * @return {@code true}
     */
    @Override
    public boolean isAvailable() {
        return true;
    }

    /**
     * 面向内部业务域发信（默认体裁 {@code MESSAGE}，支持立即发布或定时发布）。
     *
     * @param command 内部发信命令
     * @return 生成的通知主键
     */
    // REQUIRES_NEW：防止调用方在 afterCommit 回调内发信时复用已结束的外层事务同步上下文，导致回执异步派发被吞没
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public Long sendNotice(NoticeSendCommand command) {
        if (command == null) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "内部发信命令不能为空");
        }
        Long tenantId = command.getTenantId() != null ? command.getTenantId() : requireTenantId();
        String title = ExtNoticeContextSupport.trimToNull(command.getTitle());
        String content = ExtNoticeContextSupport.trimToNull(command.getContent());
        if (title == null || title.length() > 200 || content == null || content.length() > 20000) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "通知标题与正文不能为空且须在合法长度内");
        }

        NoticeTypeEnum noticeType = ExtNoticeContextSupport.requireNoticeType(
                StringUtils.hasText(command.getNoticeType())
                        ? command.getNoticeType()
                        : NoticeTypeEnum.MESSAGE.getCode()
        );
        NoticeLevelEnum level = ExtNoticeContextSupport.requireNoticeLevel(
                StringUtils.hasText(command.getLevel())
                        ? command.getLevel()
                        : NoticeLevelEnum.NORMAL.getCode()
        );
        NoticeTargetTypeEnum targetType = ExtNoticeContextSupport.requireTargetType(command.getTargetType());
        List<Long> targetIds = ExtNoticeContextSupport.normalizeTargetIds(targetType, command.getTargetIds());
        String bizUrl = ExtNoticeContextSupport.validateAndNormalizeBizUrl(command.getBizUrl());

        return TenantContextHolder.runWithTenant(tenantId, () -> {
            LocalDateTime now = nowSeconds();
            boolean isScheduled = command.getPublishTime() != null;

            ExtNotice notice = new ExtNotice();
            notice.setTenantId(tenantId);
            notice.setTitle(title);
            notice.setContent(content);
            notice.setNoticeType(noticeType.getCode());
            notice.setLevel(level.getCode());
            notice.setTargetType(targetType.getCode());
            notice.setTargetIds(ExtNoticeContextSupport.serializeTargetIds(targetIds));
            notice.setBizUrl(bizUrl);

            if (isScheduled) {
                LocalDateTime scheduleTime = requireFuturePublishTime(command.getPublishTime(), now);
                if (targetType != NoticeTargetTypeEnum.ALL) {
                    resolveTargetRecipientsOrThrow(tenantId, targetType, targetIds);
                }
                notice.setStatus(NoticeStatusEnum.SCHEDULED.getCode());
                notice.setPublishTime(scheduleTime);
                notice.setSnapshotRecipientCount(0);
                notice.setPublishUserId(command.getPublishUserId());
                notice.setPublishUserName(ExtNoticeContextSupport.trimToNull(command.getPublishUserName()));
                extNoticeMapper.insert(notice);
                return notice.getId();
            }

            List<Long> recipients = resolveTargetRecipientsOrThrow(tenantId, targetType, targetIds);
            ExtNoticeContextSupport.OperatorSnapshot operator = ExtNoticeContextSupport.resolveOperatorSnapshot(
                    command.getPublishUserId(), command.getPublishUserName()
            );
            notice.setStatus(NoticeStatusEnum.PUBLISHED.getCode());
            notice.setPublishTime(now);
            notice.setSnapshotRecipientCount(targetType == NoticeTargetTypeEnum.ALL ? 0 : recipients.size());
            notice.setPublishUserId(operator.userId());
            notice.setPublishUserName(operator.userName());
            extNoticeMapper.insert(notice);
            scheduleAfterCommitDispatch(tenantId, notice, recipients);
            return notice.getId();
        });
    }

    private Long requireTenantId() {
        return ExtNoticeContextSupport.requireEffectiveTenantId(tenantPropertiesProvider.getIfAvailable());
    }

    private ExtNotice requireNoticeInTenant(Long tenantId, Long id) {
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtNoticeResultCode.NOTICE_NOT_FOUND);
        }
        ExtNotice notice = TenantContextHolder.runWithTenant(tenantId, () -> extNoticeMapper.selectOne(
                Wrappers.<ExtNotice>lambdaQuery()
                        .eq(ExtNotice::getTenantId, tenantId)
                        .eq(ExtNotice::getId, id)
        ));
        if (notice == null) {
            throw new BusinessException(ExtNoticeResultCode.NOTICE_NOT_FOUND);
        }
        return notice;
    }

    private NormalizedNoticeInput validateAndNormalizeSaveInput(NoticeSaveRequest request) {
        if (request == null) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "请求参数不能为空");
        }
        String title = ExtNoticeContextSupport.trimToNull(request.getTitle());
        String content = ExtNoticeContextSupport.trimToNull(request.getContent());
        if (title == null || content == null) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "通知标题与正文不能为空");
        }
        NoticeTypeEnum noticeType = ExtNoticeContextSupport.requireNoticeType(request.getNoticeType());
        NoticeLevelEnum level = ExtNoticeContextSupport.requireNoticeLevel(request.getLevel());
        NoticeTargetTypeEnum targetType = ExtNoticeContextSupport.requireTargetType(request.getTargetType());
        List<Long> targetIds = ExtNoticeContextSupport.normalizeTargetIds(targetType, request.getTargetIds());
        String bizUrl = ExtNoticeContextSupport.validateAndNormalizeBizUrl(request.getBizUrl());

        String rawAction = ExtNoticeContextSupport.trimUpperToNull(request.getPublishAction());
        String action = rawAction != null ? rawAction : ACTION_DRAFT;
        if (!ACTION_DRAFT.equals(action) && !ACTION_PUBLISH.equals(action) && !ACTION_SCHEDULE.equals(action)) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "不支持的提交动作: " + request.getPublishAction());
        }
        return new NormalizedNoticeInput(
                title, content, noticeType, level, targetType, targetIds, bizUrl, action, request.getPublishTime()
        );
    }

    private static LocalDateTime nowSeconds() {
        return LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);
    }

    private static LocalDateTime requireFuturePublishTime(LocalDateTime candidate, LocalDateTime now) {
        if (candidate == null || !candidate.isAfter(now)) {
            throw new BusinessException(ExtNoticeResultCode.NOTICE_SCHEDULE_TIME_REQUIRED);
        }
        return candidate;
    }

    private List<Long> resolveTargetRecipientsOrThrow(
            Long tenantId,
            NoticeTargetTypeEnum targetType,
            List<Long> targetIds
    ) {
        if (targetType == NoticeTargetTypeEnum.ALL) {
            return Collections.emptyList();
        }
        int maxUsers = noticeProperties.getMaxTargetUsers();
        List<Long> ids = resolveTargetRecipientsBounded(tenantId, targetType, targetIds, maxUsers + 1);
        if (ids.size() > maxUsers) {
            throw new BusinessException(
                    ExtNoticeResultCode.NOTICE_TARGET_USERS_EXCEEDED,
                    "目标接收人数超出单次发送上限（" + maxUsers + " 人）"
            );
        }
        return ids;
    }

    private List<Long> resolveTargetRecipientsBounded(
            Long tenantId,
            NoticeTargetTypeEnum targetType,
            List<Long> targetIds,
            int limit
    ) {
        if (targetType == NoticeTargetTypeEnum.ALL || CollectionUtils.isEmpty(targetIds)) {
            return Collections.emptyList();
        }
        List<Long> resolved = switch (targetType) {
            case DEPT -> remoteRecipientService.resolveActiveUserIdsByDeptIds(tenantId, targetIds, limit);
            case ROLE -> remoteRecipientService.resolveActiveUserIdsByRoleIds(tenantId, targetIds, limit);
            case USER -> remoteRecipientService.resolveActiveUserIdsByUserIds(tenantId, targetIds, limit);
            case ALL -> Collections.emptyList();
        };
        return resolved != null ? resolved : Collections.emptyList();
    }

    private void scheduleAfterCommitDispatch(Long tenantId, ExtNotice notice, List<Long> recipients) {
        List<Long> recipientSnapshot = CollectionUtils.isEmpty(recipients)
                ? Collections.emptyList()
                : List.copyOf(recipients);
        NoticeDispatchContext context = NoticeDispatchContext.builder()
                .tenantId(tenantId)
                .noticeId(notice.getId())
                .title(notice.getTitle())
                .noticeType(notice.getNoticeType())
                .level(notice.getLevel())
                .targetType(notice.getTargetType())
                .bizUrl(notice.getBizUrl())
                .publishTime(notice.getPublishTime())
                .recipientUserIds(recipientSnapshot)
                .build();

        Runnable asyncTask = () -> extNoticeAsyncExecutor.execute(() -> runAsyncDispatch(context));
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    asyncTask.run();
                }
            });
        } else {
            asyncTask.run();
        }
    }

    private void runAsyncDispatch(NoticeDispatchContext context) {
        try {
            TenantContextHolder.runWithTenant(context.getTenantId(), () -> {
                if (!NoticeTargetTypeEnum.ALL.getCode().equals(context.getTargetType())
                        && !CollectionUtils.isEmpty(context.getRecipientUserIds())) {
                    receiptBatchWriter.ensureTargetedReceipts(
                            context.getTenantId(),
                            context.getNoticeId(),
                            context.getRecipientUserIds(),
                            context.getPublishTime(),
                            noticeProperties.getReceiptBatchSize()
                    );
                }
                dispatchChannelSenders(context);
            });
        } catch (Exception ex) {
            log.warn("通知异步回执写入或通道触达异常 [tenantId={}, noticeId={}]: {}",
                    context.getTenantId(), context.getNoticeId(), ex.getMessage(), ex);
        } finally {
            TenantContextHolder.clear();
        }
    }

    private void dispatchChannelSenders(NoticeDispatchContext context) {
        for (NoticeChannelSender sender : noticeChannelSendersProvider.orderedStream().toList()) {
            try {
                sender.sendAfterCommit(context);
            } catch (Exception ex) {
                log.warn("通知通道派发异常（不回滚主库） [noticeId={}, sender={}]: {}",
                        context.getNoticeId(), sender.getClass().getSimpleName(), ex.getMessage(), ex);
            }
        }
    }

    private long countReadSingleNotice(Long tenantId, Long noticeId) {
        Long count = TenantContextHolder.runWithTenant(tenantId, () -> extNoticeReceiptMapper.selectCount(
                Wrappers.<ExtNoticeReceipt>lambdaQuery()
                        .eq(ExtNoticeReceipt::getTenantId, tenantId)
                        .eq(ExtNoticeReceipt::getNoticeId, noticeId)
                        .eq(ExtNoticeReceipt::getIsRead, 1)
        ));
        return count != null ? count : 0L;
    }

    private Map<Long, Long> countReadByNoticeIds(Long tenantId, List<Long> noticeIds) {
        if (CollectionUtils.isEmpty(noticeIds)) {
            return Collections.emptyMap();
        }
        Map<Long, Long> counts = new HashMap<>(noticeIds.size());
        TenantContextHolder.runWithTenant(tenantId, () -> {
            for (List<Long> chunk : ExtNoticeContextSupport.partition(noticeIds, ExtNoticeContextSupport.MAX_SQL_CHUNK_SIZE)) {
                List<ExtNoticeReceipt> rows = extNoticeReceiptMapper.selectList(
                        Wrappers.<ExtNoticeReceipt>lambdaQuery()
                                .select(ExtNoticeReceipt::getNoticeId)
                                .eq(ExtNoticeReceipt::getTenantId, tenantId)
                                .in(ExtNoticeReceipt::getNoticeId, chunk)
                                .eq(ExtNoticeReceipt::getIsRead, 1)
                );
                for (ExtNoticeReceipt row : rows) {
                    if (row.getNoticeId() != null) {
                        counts.merge(row.getNoticeId(), 1L, Long::sum);
                    }
                }
            }
        });
        return counts;
    }

    private List<String> resolveTargetDisplayNames(
            Long tenantId,
            NoticeTargetTypeEnum targetType,
            List<Long> targetIds
    ) {
        if (targetType == NoticeTargetTypeEnum.ALL || CollectionUtils.isEmpty(targetIds)) {
            return Collections.emptyList();
        }
        return switch (targetType) {
            case DEPT -> {
                Map<Long, String> deptMap = new HashMap<>();
                flattenDeptNames(remoteRecipientService.listActiveDeptOptions(tenantId), deptMap);
                yield targetIds.stream()
                        .map(id -> deptMap.getOrDefault(id, "部门#" + id))
                        .toList();
            }
            case ROLE -> {
                Map<Long, String> roleMap = new HashMap<>();
                List<RecipientRoleOptionDTO> roles = remoteRecipientService.listActiveRoleOptions(tenantId);
                if (roles != null) {
                    for (RecipientRoleOptionDTO role : roles) {
                        roleMap.put(role.getId(), role.getRoleName());
                    }
                }
                yield targetIds.stream()
                        .map(id -> roleMap.getOrDefault(id, "角色#" + id))
                        .toList();
            }
            case USER -> {
                Map<Long, RecipientUserDTO> userMap = loadUserSummaryMap(tenantId, targetIds);
                yield targetIds.stream()
                        .map(id -> formatUserDisplay(id, userMap.get(id)))
                        .toList();
            }
            case ALL -> Collections.emptyList();
        };
    }

    private Map<Long, RecipientUserDTO> loadUserSummaryMap(Long tenantId, List<Long> userIds) {
        if (CollectionUtils.isEmpty(userIds)) {
            return Collections.emptyMap();
        }
        Map<Long, RecipientUserDTO> userMap = new HashMap<>(userIds.size());
        for (List<Long> chunk : ExtNoticeContextSupport.partition(userIds, ExtNoticeContextSupport.MAX_SQL_CHUNK_SIZE)) {
            List<RecipientUserDTO> users = remoteRecipientService.listUsersByIds(tenantId, chunk);
            if (users != null) {
                for (RecipientUserDTO user : users) {
                    userMap.put(user.getUserId(), user);
                }
            }
        }
        return userMap;
    }

    private static void flattenDeptNames(List<RecipientDeptOptionDTO> nodes, Map<Long, String> deptMap) {
        if (CollectionUtils.isEmpty(nodes)) {
            return;
        }
        for (RecipientDeptOptionDTO node : nodes) {
            if (node.getId() != null) {
                deptMap.put(node.getId(), node.getDeptName());
            }
            flattenDeptNames(node.getChildren(), deptMap);
        }
    }

    private static String formatUserDisplay(Long userId, RecipientUserDTO user) {
        if (user == null) {
            return "用户#" + userId;
        }
        if (StringUtils.hasText(user.getNickname()) && StringUtils.hasText(user.getUsername())) {
            return user.getNickname().trim() + " (" + user.getUsername().trim() + ")";
        }
        if (StringUtils.hasText(user.getNickname())) {
            return user.getNickname().trim();
        }
        if (StringUtils.hasText(user.getUsername())) {
            return user.getUsername().trim();
        }
        return "用户#" + userId;
    }

    private static ExtNoticeVO toVO(ExtNotice entity, long readCount, List<String> targetNames) {
        boolean isAll = NoticeTargetTypeEnum.ALL.getCode().equals(entity.getTargetType());
        Long unreadCount = null;
        if (!isAll) {
            int snapshot = entity.getSnapshotRecipientCount() != null ? entity.getSnapshotRecipientCount() : 0;
            unreadCount = Math.max(0L, snapshot - readCount);
        }
        return ExtNoticeVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .title(entity.getTitle())
                .content(entity.getContent())
                .noticeType(entity.getNoticeType())
                .level(entity.getLevel())
                .status(entity.getStatus())
                .targetType(entity.getTargetType())
                .targetIds(ExtNoticeContextSupport.parseSerializedTargetIds(entity.getTargetIds()))
                .targetNames(targetNames != null ? targetNames : Collections.emptyList())
                .bizUrl(entity.getBizUrl())
                .publishTime(entity.getPublishTime())
                .revokeTime(entity.getRevokeTime())
                .snapshotRecipientCount(entity.getSnapshotRecipientCount())
                .failReason(entity.getFailReason())
                .publishUserId(entity.getPublishUserId())
                .publishUserName(entity.getPublishUserName())
                .readCount(readCount)
                .unreadCount(unreadCount)
                .createBy(entity.getCreateBy())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    private static NoticeReceiptVO toReceiptVO(ExtNoticeReceipt receipt, RecipientUserDTO user) {
        return NoticeReceiptVO.builder()
                .id(receipt.getId())
                .noticeId(receipt.getNoticeId())
                .userId(receipt.getUserId())
                .username(user != null ? user.getUsername() : null)
                .nickname(user != null ? user.getNickname() : null)
                .deptName(user != null ? user.getDeptName() : null)
                .isRead(receipt.getIsRead())
                .readTime(receipt.getReadTime())
                .isHidden(receipt.getIsHidden())
                .hiddenTime(receipt.getHiddenTime())
                .createTime(receipt.getCreateTime())
                .build();
    }

    private record NormalizedNoticeInput(
            String title,
            String content,
            NoticeTypeEnum noticeType,
            NoticeLevelEnum level,
            NoticeTargetTypeEnum targetType,
            List<Long> targetIds,
            String bizUrl,
            String action,
            LocalDateTime publishTime
    ) {
    }
}
