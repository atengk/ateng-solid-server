package io.github.atengk.solid.ext.screen.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import cn.dev33.satoken.stp.StpLogic;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.screen.request.ScreenCreateRequest;
import io.github.atengk.solid.ext.screen.request.ScreenDraftSaveRequest;
import io.github.atengk.solid.ext.screen.request.ScreenImportRequest;
import io.github.atengk.solid.ext.screen.request.ScreenMetricPreviewRequest;
import io.github.atengk.solid.ext.screen.request.ScreenPageQuery;
import io.github.atengk.solid.ext.screen.request.ScreenShareCreateRequest;
import io.github.atengk.solid.ext.screen.request.ScreenUpdateRequest;
import io.github.atengk.solid.ext.screen.request.ScreenVersionActionRequest;
import io.github.atengk.solid.ext.screen.request.ScreenWsTicketRequest;
import io.github.atengk.solid.ext.screen.schema.ScreenSchema;
import io.github.atengk.solid.ext.screen.service.ScreenManageService;
import io.github.atengk.solid.ext.screen.service.ScreenMetricQueryService;
import io.github.atengk.solid.ext.screen.service.ScreenShareManageService;
import io.github.atengk.solid.ext.screen.support.ScreenContextSupport;
import io.github.atengk.solid.ext.screen.support.ScreenPresetTemplateFactory;
import io.github.atengk.solid.ext.screen.vo.ScreenDetailVO;
import io.github.atengk.solid.ext.screen.vo.ScreenExportVO;
import io.github.atengk.solid.ext.screen.vo.ScreenMetricGroupVO;
import io.github.atengk.solid.ext.screen.vo.ScreenPageItemVO;
import io.github.atengk.solid.ext.screen.vo.ScreenRuntimeVO;
import io.github.atengk.solid.ext.screen.vo.ScreenShareCreatedVO;
import io.github.atengk.solid.ext.screen.vo.ScreenShareVO;
import io.github.atengk.solid.ext.screen.vo.ScreenSnapshotVO;
import io.github.atengk.solid.ext.screen.vo.ScreenWidgetMetricResultVO;
import io.github.atengk.solid.ext.screen.vo.ScreenWsTicketVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 实时数据大屏管理端全生命周期控制器（路由前缀：{@code /admin/ext/screen}）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@RestController
@RequestMapping("/admin/ext/screen")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.screen", name = "enabled", havingValue = "true")
public class ScreenAdminController {

    private final ScreenManageService screenManageService;
    private final ScreenMetricQueryService screenMetricQueryService;
    private final ScreenShareManageService screenShareManageService;

    /**
     * 获取当前容器已注册的全部白名单指标分组目录。
     *
     * @return 分组白名单指标目录
     */
    @SaCheckPermission("ext:screen:list")
    @GetMapping("/metrics")
    public Result<List<ScreenMetricGroupVO>> listMetrics() {
        return Result.success(screenMetricQueryService.listCatalogGroups());
    }

    /**
     * 获取开箱 1920x1080 24 列 6 类卡片预设模板。
     *
     * @return 默认画布预设模板
     */
    @SaCheckPermission("ext:screen:list")
    @GetMapping("/templates/default")
    public Result<ScreenSchema> defaultTemplate() {
        return Result.success(ScreenPresetTemplateFactory.buildDefaultTemplate());
    }

    /**
     * 分页查询当前租户下的大屏列表。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:screen:list")
    @GetMapping("/page")
    public Result<PageResult<ScreenPageItemVO>> page(@Valid ScreenPageQuery query) {
        return Result.success(screenManageService.pageScreens(query));
    }

    /**
     * 查询指定大屏详情（含草稿与已发布双版本结构）。
     *
     * @param id 大屏主键
     * @return 大屏详情视图
     */
    @SaCheckPermission("ext:screen:list")
    @GetMapping("/{id:\\d+}")
    public Result<ScreenDetailVO> detail(@PathVariable Long id) {
        return Result.success(screenManageService.getScreenDetail(id));
    }

    /**
     * 新建实时数据大屏（初始状态为 {@code DRAFT}）。
     *
     * @param request 新建请求参数
     * @return 新建后的大屏详情
     */
    @SaCheckPermission("ext:screen:create")
    @OperateLog(module = "实时大屏", type = OperateTypeEnum.INSERT, description = "新建大屏")
    @PostMapping
    public Result<ScreenDetailVO> create(@Valid @RequestBody ScreenCreateRequest request) {
        return Result.success(screenManageService.createScreen(request));
    }

    /**
     * 编辑大屏基础元信息。
     *
     * @param id      大屏主键
     * @param request 编辑参数
     * @return 更新后的大屏详情
     */
    @SaCheckPermission("ext:screen:update")
    @OperateLog(module = "实时大屏", type = OperateTypeEnum.UPDATE, description = "编辑大屏元信息")
    @PutMapping("/{id:\\d+}")
    public Result<ScreenDetailVO> update(
            @PathVariable Long id,
            @Valid @RequestBody ScreenUpdateRequest request
    ) {
        return Result.success(screenManageService.updateScreen(id, request));
    }

    /**
     * 逻辑删除大屏并级联软删关联分享配置。
     *
     * @param id 大屏主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:screen:delete")
    @OperateLog(module = "实时大屏", type = OperateTypeEnum.DELETE, description = "删除大屏")
    @DeleteMapping("/{id:\\d+}")
    public Result<Void> delete(@PathVariable Long id) {
        screenManageService.deleteScreen(id);
        return Result.success();
    }

    /**
     * 保存设计器草稿画布结构（绝不覆盖运行中已发布快照）。
     *
     * @param id      大屏主键
     * @param request 草稿保存请求
     * @return 更新后的大屏详情
     */
    @SaCheckPermission("ext:screen:design")
    @OperateLog(module = "实时大屏", type = OperateTypeEnum.UPDATE, description = "保存大屏草稿画布")
    @PutMapping("/{id}/draft")
    public Result<ScreenDetailVO> saveDraft(
            @PathVariable Long id,
            @Valid @RequestBody ScreenDraftSaveRequest request
    ) {
        return Result.success(screenManageService.saveDraft(id, request));
    }

    /**
     * 放弃未发布的草稿修改并还原至最近一次已发布快照。
     *
     * @param id      大屏主键
     * @param request 可选乐观锁版本请求
     * @return 还原后的大屏详情
     */
    @SaCheckPermission("ext:screen:design")
    @OperateLog(module = "实时大屏", type = OperateTypeEnum.UPDATE, description = "放弃大屏草稿还原")
    @PostMapping("/{id}/draft/discard")
    public Result<ScreenDetailVO> discardDraft(
            @PathVariable Long id,
            @RequestBody(required = false) ScreenVersionActionRequest request
    ) {
        return Result.success(screenManageService.discardDraft(id, request != null ? request.getVersion() : null));
    }

    /**
     * 发布或重新发布大屏。
     *
     * @param id      大屏主键
     * @param request 可选乐观锁版本请求
     * @return 发布后的大屏详情
     */
    @SaCheckPermission("ext:screen:publish")
    @OperateLog(module = "实时大屏", type = OperateTypeEnum.UPDATE, description = "发布大屏")
    @PostMapping("/{id}/publish")
    public Result<ScreenDetailVO> publish(
            @PathVariable Long id,
            @RequestBody(required = false) ScreenVersionActionRequest request
    ) {
        return Result.success(screenManageService.publishScreen(id, request != null ? request.getVersion() : null));
    }

    /**
     * 下线已发布大屏。
     *
     * @param id      大屏主键
     * @param request 可选乐观锁版本请求
     * @return 下线后的大屏详情
     */
    @SaCheckPermission("ext:screen:publish")
    @OperateLog(module = "实时大屏", type = OperateTypeEnum.UPDATE, description = "下线大屏")
    @PostMapping("/{id}/offline")
    public Result<ScreenDetailVO> offline(
            @PathVariable Long id,
            @RequestBody(required = false) ScreenVersionActionRequest request
    ) {
        return Result.success(screenManageService.offlineScreen(id, request != null ? request.getVersion() : null));
    }

    /**
     * 导入脱敏大屏 JSON 载体（{@code CREATE} 校验新建权限，{@code OVERWRITE_DRAFT} 校验设计权限）。
     *
     * @param request 导入请求参数
     * @return 导入后的大屏详情
     */
    @SaCheckPermission(value = {"ext:screen:create", "ext:screen:design"}, mode = SaMode.OR)
    @OperateLog(module = "实时大屏", type = OperateTypeEnum.INSERT, description = "导入大屏画布")
    @PostMapping("/import")
    public Result<ScreenDetailVO> importScreen(@Valid @RequestBody ScreenImportRequest request) {
        String mode = ScreenContextSupport.trimToNull(request.getMode());
        if (mode != null && "OVERWRITE_DRAFT".equalsIgnoreCase(mode)) {
            LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE).checkPermission("ext:screen:design");
        } else {
            LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE).checkPermission("ext:screen:create");
        }
        return Result.success(screenManageService.importScreen(request));
    }

    /**
     * 导出脱敏可移植的大屏 JSON 载体。
     *
     * @param id 大屏主键
     * @return 脱敏导出视图
     */
    @SaCheckPermission("ext:screen:list")
    @GetMapping("/{id}/export")
    public Result<ScreenExportVO> exportScreen(@PathVariable Long id) {
        return Result.success(screenManageService.exportScreen(id));
    }

    /**
     * 设计器按需单卡或批量预览白名单指标数据（带 3 秒超时隔离）。
     *
     * @param request 预览请求
     * @return 指标数据预览结果集合
     */
    @SaCheckPermission("ext:screen:design")
    @PostMapping("/metrics/preview")
    public Result<List<ScreenWidgetMetricResultVO>> previewMetrics(
            @Valid @RequestBody ScreenMetricPreviewRequest request
    ) {
        return Result.success(screenMetricQueryService.preview(request));
    }

    /**
     * 获取管理端运行态元信息与画布结构（{@code mode=draft} 强制校验 {@code ext:screen:design}）。
     *
     * @param id   大屏主键
     * @param mode 运行模式（{@code published} 或 {@code draft}）
     * @return 运行态响应视图
     */
    @SaCheckPermission("ext:screen:list")
    @GetMapping("/{id}/runtime")
    public Result<ScreenRuntimeVO> runtime(
            @PathVariable Long id,
            @RequestParam(defaultValue = "published") String mode
    ) {
        if ("draft".equalsIgnoreCase(mode)) {
            LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE).checkPermission("ext:screen:design");
        }
        return Result.success(screenManageService.getRuntime(id, mode));
    }

    /**
     * 批量采集运行态整屏首帧或降级轮询指标快照（{@code mode=draft} 强制校验 {@code ext:screen:design}）。
     *
     * @param id   大屏主键
     * @param mode 运行模式（{@code published} 或 {@code draft}）
     * @return 整屏指标快照视图
     */
    @SaCheckPermission("ext:screen:list")
    @PostMapping("/{id}/metrics/snapshot")
    public Result<ScreenSnapshotVO> snapshot(
            @PathVariable Long id,
            @RequestParam(defaultValue = "published") String mode
    ) {
        if ("draft".equalsIgnoreCase(mode)) {
            LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE).checkPermission("ext:screen:design");
        }
        return Result.success(screenManageService.snapshot(id, mode));
    }

    /**
     * 基于当前后台登录态与工作租户签发 15 秒一次性 {@code rtkt_} WebSocket 握手短票据。
     *
     * @param request 可选目标大屏与运行模式参数
     * @return 一次性短票据响应视图
     */
    @SaCheckPermission("ext:screen:list")
    @PostMapping("/ws-ticket")
    public Result<ScreenWsTicketVO> issueWsTicket(
            @RequestBody(required = false) ScreenWsTicketRequest request
    ) {
        StpLogic adminLogic = LoginHelper.getStpLogic(SolidConstants.ADMIN_LOGIN_TYPE);
        String mode = request != null ? ScreenContextSupport.trimToNull(request.getMode()) : null;
        if ("draft".equalsIgnoreCase(mode)) {
            adminLogic.checkPermission("ext:screen:design");
        }
        LoginUser loginUser = LoginHelper.getLoginUser(SolidConstants.ADMIN_LOGIN_TYPE);
        String userId = loginUser != null && StringUtils.hasText(loginUser.getUserId())
                ? loginUser.getUserId()
                : adminLogic.getLoginIdAsString();
        Long originTenantId = parseLongSafely(loginUser != null ? loginUser.getTenantId() : null);
        Set<String> roles = (loginUser != null && !loginUser.getRoles().isEmpty())
                ? loginUser.getRoles()
                : new LinkedHashSet<>(adminLogic.getRoleList());
        Set<String> permissions = (loginUser != null && !loginUser.getPermissions().isEmpty())
                ? loginUser.getPermissions()
                : new LinkedHashSet<>(adminLogic.getPermissionList());

        return Result.success(screenShareManageService.issueAdminWsTicket(
                userId,
                originTenantId,
                roles != null ? roles : Collections.emptySet(),
                permissions != null ? permissions : Collections.emptySet(),
                request
        ));
    }

    /**
     * 列出指定大屏关联的受控投屏分享记录（永久脱敏，不含明文令牌）。
     *
     * @param id 大屏主键
     * @return 脱敏分享列表
     */
    @SaCheckPermission("ext:screen:share")
    @GetMapping("/{id}/shares")
    public Result<List<ScreenShareVO>> listShares(@PathVariable Long id) {
        return Result.success(screenShareManageService.listShares(id));
    }

    /**
     * 创建受控免登录投屏分享（仅生成瞬间唯一一次返回完整 {@code shareToken} 与路径）。
     *
     * @param id      大屏主键
     * @param request 创建参数
     * @return 含一次性明文令牌的创建视图
     */
    @SaCheckPermission("ext:screen:share")
    @OperateLog(module = "实时大屏", type = OperateTypeEnum.INSERT, description = "创建大屏投屏分享")
    @PostMapping("/{id}/shares")
    public Result<ScreenShareCreatedVO> createShare(
            @PathVariable Long id,
            @Valid @RequestBody ScreenShareCreateRequest request
    ) {
        return Result.success(screenShareManageService.createShare(id, request));
    }

    /**
     * 手动撤销指定投屏分享并即时踢断全部关联在线投屏会话。
     *
     * @param shareId 分享主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:screen:share")
    @OperateLog(module = "实时大屏", type = OperateTypeEnum.UPDATE, description = "撤销大屏投屏分享")
    @PostMapping("/shares/{shareId}/revoke")
    public Result<Void> revokeShare(@PathVariable Long shareId) {
        screenShareManageService.revokeShare(shareId);
        return Result.success();
    }

    /**
     * 逻辑删除指定投屏分享并即时清理在线会话与访问票据。
     *
     * @param shareId 分享主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:screen:share")
    @OperateLog(module = "实时大屏", type = OperateTypeEnum.DELETE, description = "删除大屏投屏分享")
    @DeleteMapping("/shares/{shareId}")
    public Result<Void> deleteShare(@PathVariable Long shareId) {
        screenShareManageService.deleteShare(shareId);
        return Result.success();
    }

    private static Long parseLongSafely(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
