package io.github.atengk.solid.ext.notice.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.mybatisplus.util.PageUtil;
import io.github.atengk.solid.common.result.CommonBizResultCode;
import io.github.atengk.solid.ext.notice.entity.ExtNotice;
import io.github.atengk.solid.ext.notice.entity.ExtNoticeReceipt;
import io.github.atengk.solid.ext.notice.enums.ExtNoticeResultCode;
import io.github.atengk.solid.ext.notice.enums.NoticeStatusEnum;
import io.github.atengk.solid.ext.notice.enums.NoticeTargetTypeEnum;
import io.github.atengk.solid.ext.notice.mapper.ExtNoticeMapper;
import io.github.atengk.solid.ext.notice.mapper.ExtNoticeReceiptMapper;
import io.github.atengk.solid.ext.notice.properties.SolidExtNoticeProperties;
import io.github.atengk.solid.ext.notice.request.NoticeInboxQueryRequest;
import io.github.atengk.solid.ext.notice.request.NoticeInboxSyncRequest;
import io.github.atengk.solid.ext.notice.support.ExtNoticeContextSupport;
import io.github.atengk.solid.ext.notice.support.ExtNoticePersonalAccessSupport;
import io.github.atengk.solid.ext.notice.support.ExtNoticePersonalAccessSupport.PersonalActor;
import io.github.atengk.solid.ext.notice.support.ExtNoticeReceiptBatchWriter;
import io.github.atengk.solid.ext.notice.vo.NoticeInboxSyncVO;
import io.github.atengk.solid.ext.notice.vo.NoticeInboxVO;
import io.github.atengk.solid.system.api.dto.AdminProfileDTO;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 终端用户个人收件箱、未读计数、全员零扇出动态聚合与惰性已读/隐藏服务（严格锁定登录人 {@code ownerTenantId}）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@RequiredArgsConstructor
public class ExtNoticeInboxService {

    private static final int DEFAULT_SYNC_LIMIT = 50;
    private static final int MAX_SYNC_LIMIT = 100;

    private final ExtNoticeMapper extNoticeMapper;
    private final ExtNoticeReceiptMapper extNoticeReceiptMapper;
    private final ExtNoticeReceiptBatchWriter receiptBatchWriter;
    private final ExtNoticePersonalAccessSupport personalAccessSupport;
    private final RemoteUserService remoteUserService;
    private final SolidExtNoticeProperties noticeProperties;

    /**
     * 分页查询个人收件箱可见通知（严格锁定 {@code ownerTenantId}，全员公告按账号创建时间过滤）。
     *
     * @param query 分页与筛选参数
     * @return 收件箱分页视图
     */
    public PageResult<NoticeInboxVO> pageInbox(NoticeInboxQueryRequest query) {
        PersonalActor actor = personalAccessSupport.requireAuthenticatedOwnerWithPackageGate();
        NoticeInboxQueryRequest safeQuery = query != null ? query : new NoticeInboxQueryRequest();
        Integer isRead = safeQuery.getIsRead();
        if (isRead != null && isRead != 0 && isRead != 1) {
            throw new BusinessException(CommonBizResultCode.PARAM_INVALID, "已读筛选参数仅支持 0 或 1");
        }
        String noticeType = ExtNoticeContextSupport.normalizeOptionalNoticeType(safeQuery.getNoticeType());
        String level = ExtNoticeContextSupport.normalizeOptionalLevel(safeQuery.getLevel());
        String likeTitlePattern = ExtNoticeContextSupport.buildContainsLikePattern(safeQuery.getTitle());

        Page<ExtNotice> normalized = PageUtil.toPage(
                safeQuery, ExtNotice.class, false, ExtNoticeContextSupport.DEFAULT_MAX_PAGE_SIZE
        );
        Page<NoticeInboxVO> pageRequest = new Page<>(normalized.getCurrent(), normalized.getSize());
        LocalDateTime userCreateTime = loadUserCreateTime(actor);

        Page<NoticeInboxVO> result = TenantContextHolder.runWithTenant(actor.ownerTenantId(), () ->
                extNoticeMapper.selectInboxPage(
                        pageRequest,
                        actor.ownerTenantId(),
                        actor.userId(),
                        userCreateTime,
                        noticeType,
                        level,
                        isRead,
                        likeTitlePattern,
                        safeQuery.getSincePublishTime(),
                        false
                )
        );
        if (result == null || CollectionUtils.isEmpty(result.getRecords())) {
            return PageResult.empty();
        }
        return PageResult.of(
                result.getRecords(), result.getTotal(), result.getCurrent(), result.getSize(), result.getPages()
        );
    }

    /**
     * 查询顶栏最近通知列表（默认最多 {@code inboxRecentLimit} 条，优先展示未读）。
     *
     * @param limit 可选返回条数上限（为空取配置默认值）
     * @return 最近可见通知列表
     */
    public List<NoticeInboxVO> listRecentInbox(Integer limit) {
        PersonalActor actor = personalAccessSupport.requireAuthenticatedOwnerWithPackageGate();
        int maxLimit = noticeProperties.getInboxRecentLimit();
        int effectiveLimit = limit == null ? maxLimit : Math.min(Math.max(1, limit), maxLimit);
        Page<NoticeInboxVO> pageRequest = new Page<>(1, effectiveLimit, false);
        LocalDateTime userCreateTime = loadUserCreateTime(actor);

        Page<NoticeInboxVO> result = TenantContextHolder.runWithTenant(actor.ownerTenantId(), () ->
                extNoticeMapper.selectInboxPage(
                        pageRequest,
                        actor.ownerTenantId(),
                        actor.userId(),
                        userCreateTime,
                        null,
                        null,
                        null,
                        null,
                        null,
                        true
                )
        );
        if (result == null || CollectionUtils.isEmpty(result.getRecords())) {
            return Collections.emptyList();
        }
        return result.getRecords();
    }

    /**
     * 按 {@code (publish_time, id)} 升序元组游标增量同步个人收件箱最新条目及真实已读/隐藏状态。
     *
     * @param request 增量游标请求参数
     * @return 增量同步结果与下一次游标信息
     */
    public NoticeInboxSyncVO syncInbox(NoticeInboxSyncRequest request) {
        PersonalActor actor = personalAccessSupport.requireAuthenticatedOwnerWithPackageGate();
        NoticeInboxSyncRequest safeReq = request != null ? request : new NoticeInboxSyncRequest();
        LocalDateTime sincePublishTime = safeReq.getSincePublishTime();
        Long afterNoticeId = safeReq.getAfterNoticeId();
        if (sincePublishTime == null && afterNoticeId != null) {
            throw new BusinessException(
                    ExtNoticeResultCode.NOTICE_SYNC_CURSOR_INVALID,
                    "传入 afterNoticeId 时必须同时提供 sincePublishTime"
            );
        }
        if (afterNoticeId != null && afterNoticeId <= 0L) {
            throw new BusinessException(
                    ExtNoticeResultCode.NOTICE_SYNC_CURSOR_INVALID,
                    "afterNoticeId 必须为正整数"
            );
        }
        Integer rawLimit = safeReq.getLimit();
        if (rawLimit != null && rawLimit < 1) {
            throw new BusinessException(
                    ExtNoticeResultCode.NOTICE_SYNC_CURSOR_INVALID,
                    "limit 必须为正整数"
            );
        }
        int effectiveLimit = rawLimit == null ? DEFAULT_SYNC_LIMIT : Math.min(rawLimit, MAX_SYNC_LIMIT);
        LocalDateTime userCreateTime = loadUserCreateTime(actor);

        // 多查 1 条以精确判断 hasMore，避免额外 COUNT 查询
        Page<NoticeInboxVO> pageRequest = new Page<>(1L, effectiveLimit + 1L, false);
        Page<NoticeInboxVO> batch = TenantContextHolder.runWithTenant(actor.ownerTenantId(), () ->
                extNoticeMapper.selectInboxSyncBatch(
                        pageRequest,
                        actor.ownerTenantId(),
                        actor.userId(),
                        userCreateTime,
                        sincePublishTime,
                        afterNoticeId
                )
        );
        List<NoticeInboxVO> fetched = batch != null && batch.getRecords() != null
                ? batch.getRecords()
                : Collections.emptyList();
        boolean hasMore = fetched.size() > effectiveLimit;
        List<NoticeInboxVO> items = hasMore
                ? new ArrayList<>(fetched.subList(0, effectiveLimit))
                : fetched;

        LocalDateTime nextSincePublishTime = sincePublishTime;
        Long nextAfterNoticeId = afterNoticeId;
        if (!items.isEmpty()) {
            NoticeInboxVO last = items.get(items.size() - 1);
            nextSincePublishTime = last.getPublishTime();
            nextAfterNoticeId = last.getId();
        }
        return NoticeInboxSyncVO.builder()
                .items(items)
                .nextSincePublishTime(nextSincePublishTime)
                .nextAfterNoticeId(nextAfterNoticeId)
                .hasMore(hasMore)
                .build();
    }

    /**
     * 查看单条收件箱通知详情（自动核验可见边界并将未读记录置为已读）。
     *
     * @param id 通知主键
     * @return 包含纯文本正文的个人通知详情视图
     */
    public NoticeInboxVO getInboxDetail(Long id) {
        PersonalActor actor = personalAccessSupport.requireAuthenticatedOwnerWithPackageGate();
        VisibleNoticeAccess access = requireVisibleNoticeForActor(actor, id, false);
        ExtNoticeReceipt receipt = receiptBatchWriter.markSingleReadIdempotently(
                actor.ownerTenantId(), id, actor.userId(), access.receipt(), LocalDateTime.now()
        );
        ExtNotice notice = access.notice();
        return NoticeInboxVO.builder()
                .id(notice.getId())
                .noticeType(notice.getNoticeType())
                .level(notice.getLevel())
                .title(notice.getTitle())
                .content(notice.getContent())
                .targetType(notice.getTargetType())
                .bizUrl(notice.getBizUrl())
                .publishTime(notice.getPublishTime())
                .isRead(receipt != null && receipt.getIsRead() != null ? receipt.getIsRead() : 1)
                .readTime(receipt != null ? receipt.getReadTime() : null)
                .isHidden(receipt != null && receipt.getIsHidden() != null ? receipt.getIsHidden() : 0)
                .build();
    }

    /**
     * 统计当前登录人在归属租户下的未读通知总数。
     *
     * @return 未读通知数
     */
    public long getUnreadCount() {
        PersonalActor actor = personalAccessSupport.requireAuthenticatedOwnerWithPackageGate();
        LocalDateTime userCreateTime = loadUserCreateTime(actor);
        return TenantContextHolder.runWithTenant(actor.ownerTenantId(), () ->
                extNoticeMapper.countInboxUnread(actor.ownerTenantId(), actor.userId(), userCreateTime)
        );
    }

    /**
     * 将单条收件箱通知幂等标记为已读（全员公告首次已读时自动惰性补建回执）。
     *
     * @param id 通知主键
     */
    public void markRead(Long id) {
        PersonalActor actor = personalAccessSupport.requireAuthenticatedOwnerWithPackageGate();
        VisibleNoticeAccess access = requireVisibleNoticeForActor(actor, id, false);
        receiptBatchWriter.markSingleReadIdempotently(
                actor.ownerTenantId(), id, actor.userId(), access.receipt(), LocalDateTime.now()
        );
    }

    /**
     * 两步法全部已读：更新已有可见未读回执并分批为缺失回执的有效全员公告补插已读回执。
     */
    public void markAllRead() {
        PersonalActor actor = personalAccessSupport.requireAuthenticatedOwnerWithPackageGate();
        LocalDateTime userCreateTime = loadUserCreateTime(actor);

        List<Long> unreadReceiptIds = TenantContextHolder.runWithTenant(actor.ownerTenantId(), () ->
                extNoticeMapper.selectVisibleUnreadReceiptIds(actor.ownerTenantId(), actor.userId())
        );
        List<Long> missingAllNoticeIds = TenantContextHolder.runWithTenant(actor.ownerTenantId(), () ->
                extNoticeMapper.selectMissingAllNoticeIdsForReadAll(
                        actor.ownerTenantId(), actor.userId(), userCreateTime
                )
        );
        receiptBatchWriter.executeReadAllTwoStepIdempotently(
                actor.ownerTenantId(),
                actor.userId(),
                unreadReceiptIds,
                missingAllNoticeIds,
                LocalDateTime.now(),
                noticeProperties.getReceiptBatchSize()
        );
    }

    /**
     * 从个人收件箱隐藏移除单条通知（严禁篡改 {@code is_read} 与真实已读人数）。
     *
     * @param id 通知主键
     */
    public void hideNotice(Long id) {
        PersonalActor actor = personalAccessSupport.requireAuthenticatedOwnerWithPackageGate();
        VisibleNoticeAccess access = requireVisibleNoticeForActor(actor, id, true);
        receiptBatchWriter.hideSingleIdempotently(
                actor.ownerTenantId(), id, actor.userId(), access.receipt(), LocalDateTime.now()
        );
    }

    private VisibleNoticeAccess requireVisibleNoticeForActor(
            PersonalActor actor,
            Long noticeId,
            boolean allowAlreadyHidden
    ) {
        if (noticeId == null || noticeId <= 0L) {
            throw new BusinessException(ExtNoticeResultCode.NOTICE_NOT_FOUND);
        }
        LocalDateTime userCreateTime = loadUserCreateTime(actor);
        return TenantContextHolder.runWithTenant(actor.ownerTenantId(), () -> {
            ExtNotice notice = extNoticeMapper.selectOne(
                    Wrappers.<ExtNotice>lambdaQuery()
                            .eq(ExtNotice::getTenantId, actor.ownerTenantId())
                            .eq(ExtNotice::getId, noticeId)
                            .eq(ExtNotice::getStatus, NoticeStatusEnum.PUBLISHED.getCode())
            );
            if (notice == null) {
                throw new BusinessException(ExtNoticeResultCode.NOTICE_NOT_FOUND);
            }

            ExtNoticeReceipt receipt = extNoticeReceiptMapper.selectOne(
                    Wrappers.<ExtNoticeReceipt>lambdaQuery()
                            .eq(ExtNoticeReceipt::getTenantId, actor.ownerTenantId())
                            .eq(ExtNoticeReceipt::getNoticeId, noticeId)
                            .eq(ExtNoticeReceipt::getUserId, actor.userId())
            );

            boolean isAll = NoticeTargetTypeEnum.ALL.getCode().equals(notice.getTargetType());
            if (!isAll && receipt == null) {
                throw new BusinessException(ExtNoticeResultCode.NOTICE_NOT_FOUND);
            }
            if (isAll && userCreateTime != null && notice.getPublishTime() != null
                    && notice.getPublishTime().isBefore(userCreateTime)) {
                throw new BusinessException(ExtNoticeResultCode.NOTICE_NOT_FOUND);
            }
            if (!allowAlreadyHidden && receipt != null && Integer.valueOf(1).equals(receipt.getIsHidden())) {
                throw new BusinessException(ExtNoticeResultCode.NOTICE_NOT_FOUND);
            }
            return new VisibleNoticeAccess(notice, receipt);
        });
    }

    private LocalDateTime loadUserCreateTime(PersonalActor actor) {
        AdminProfileDTO profile = TenantContextHolder.runWithTenant(actor.ownerTenantId(), () ->
                remoteUserService.getAdminProfile(actor.ownerTenantId(), actor.userId())
        );
        return profile != null ? profile.getCreateTime() : null;
    }

    private record VisibleNoticeAccess(ExtNotice notice, ExtNoticeReceipt receipt) {
    }
}
