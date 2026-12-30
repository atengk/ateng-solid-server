package io.github.atengk.solid.ext.notice.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.solid.ext.notice.request.NoticeInboxQueryRequest;
import io.github.atengk.solid.ext.notice.request.NoticeInboxSyncRequest;
import io.github.atengk.solid.ext.notice.request.NoticeUserPrefUpdateRequest;
import io.github.atengk.solid.ext.notice.service.ExtNoticeInboxService;
import io.github.atengk.solid.ext.notice.service.ExtNoticePreferenceService;
import io.github.atengk.solid.ext.notice.vo.NoticeInboxSyncVO;
import io.github.atengk.solid.ext.notice.vo.NoticeInboxVO;
import io.github.atengk.solid.ext.notice.vo.NoticeUserPrefVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 终端用户个人收件箱、顶栏最近通知与未读统计控制器（路由前缀：{@code /admin/ext/notice}），
 * 仅按登录人归属租户 {@code ownerTenantId} 套餐准入并在跨租户观察态下保持锁定 {@code ownerTenantId}。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@SaCheckLogin
@RestController
@RequestMapping("/admin/ext/notice")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.notice", name = "enabled", havingValue = "true")
public class ExtNoticeInboxController {

    private final ExtNoticeInboxService extNoticeInboxService;
    private final ExtNoticePreferenceService extNoticePreferenceService;

    /**
     * 分页查询登录人个人收件箱可见通知列表（不返回大正文）。
     *
     * @param query 分页与筛选参数
     * @return 个人收件箱分页列表
     */
    @GetMapping("/inbox/page")
    public Result<PageResult<NoticeInboxVO>> pageInbox(@Valid NoticeInboxQueryRequest query) {
        return Result.success(extNoticeInboxService.pageInbox(query));
    }

    /**
     * 获取顶栏铃铛抽屉展示的最近通知列表（默认最多 8 条，优先未读）。
     *
     * @param limit 可选返回条数上限
     * @return 最近通知摘要列表
     */
    @GetMapping("/inbox/recent")
    public Result<List<NoticeInboxVO>> recentInbox(
            @RequestParam(value = "limit", required = false) Integer limit
    ) {
        return Result.success(extNoticeInboxService.listRecentInbox(limit));
    }

    /**
     * 按 {@code (publish_time, id)} 升序元组游标增量同步个人收件箱最新条目及真实已读/隐藏状态。
     *
     * @param request 增量同步游标参数
     * @return 增量同步视图
     */
    @GetMapping("/inbox/sync")
    public Result<NoticeInboxSyncVO> syncInbox(NoticeInboxSyncRequest request) {
        return Result.success(extNoticeInboxService.syncInbox(request));
    }

    /**
     * 查看个人收件箱单条通知详情（含纯文本正文，并自动标为已读）。
     *
     * @param id 通知主键
     * @return 个人通知详情视图
     */
    @GetMapping("/inbox/{id}")
    public Result<NoticeInboxVO> detail(@PathVariable Long id) {
        return Result.success(extNoticeInboxService.getInboxDetail(id));
    }

    /**
     * 获取登录人当前归属租户下的未读通知总数。
     *
     * @return 未读计数
     */
    @GetMapping("/unread-count")
    public Result<Long> unreadCount() {
        return Result.success(extNoticeInboxService.getUnreadCount());
    }

    /**
     * 单条通知幂等标记为已读。
     *
     * @param id 通知主键
     * @return 空成功响应
     */
    @PutMapping("/inbox/{id}/read")
    public Result<Void> markRead(@PathVariable Long id) {
        extNoticeInboxService.markRead(id);
        return Result.success();
    }

    /**
     * 一键全部已读（两步法幂等收敛可见已有未读回执与缺失全员公告回执）。
     *
     * @return 空成功响应
     */
    @PutMapping("/inbox/read-all")
    public Result<Void> markAllRead() {
        extNoticeInboxService.markAllRead();
        return Result.success();
    }

    /**
     * 从个人收件箱隐藏移除单条通知（严禁篡改真实已读状态）。
     *
     * @param id 通知主键
     * @return 空成功响应
     */
    @PutMapping("/inbox/{id}/hide")
    public Result<Void> hide(@PathVariable Long id) {
        extNoticeInboxService.hideNotice(id);
        return Result.success();
    }

    /**
     * 获取当前登录人在归属租户下的跨端免打扰偏好配置。
     *
     * @return 跨端免打扰偏好视图
     */
    @GetMapping("/preferences")
    public Result<NoticeUserPrefVO> getPreferences() {
        return Result.success(extNoticePreferenceService.getCurrentUserPreference());
    }

    /**
     * 保存或更新当前登录人在归属租户下的跨端免打扰偏好配置。
     *
     * @param request 免打扰偏好更新请求体
     * @return 更新后的偏好视图
     */
    @PutMapping("/preferences")
    public Result<NoticeUserPrefVO> updatePreferences(@RequestBody NoticeUserPrefUpdateRequest request) {
        return Result.success(extNoticePreferenceService.updateCurrentUserPreference(request));
    }
}
