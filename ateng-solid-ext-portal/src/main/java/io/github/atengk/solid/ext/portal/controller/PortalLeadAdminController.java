package io.github.atengk.solid.ext.portal.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.excel.util.ExcelWebUtil;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.boot.web.ratelimit.annotation.LimitType;
import io.github.atengk.boot.web.ratelimit.annotation.RateLimiter;
import io.github.atengk.solid.ext.portal.excel.PortalLeadExportVO;
import io.github.atengk.solid.ext.portal.request.PortalLeadFollowRequest;
import io.github.atengk.solid.ext.portal.request.PortalLeadPageQuery;
import io.github.atengk.solid.ext.portal.service.PortalLeadAdminService;
import io.github.atengk.solid.ext.portal.vo.PortalLeadDetailVO;
import io.github.atengk.solid.ext.portal.vo.PortalLeadPageItemVO;
import io.github.atengk.solid.ext.portal.vo.PortalRecipientOptionVO;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 门户管理端商机留资治理、在职员工选人与 Fesod 脱敏流式导出控制器（路由前缀：{@code /admin/ext/portal}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@RestController
@RequestMapping("/admin/ext/portal")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.portal", name = "enabled", havingValue = "true")
public class PortalLeadAdminController {

    private static final int EXPORT_PAGE_SIZE = 500;
    private static final DateTimeFormatter FILENAME_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final PortalLeadAdminService leadAdminService;

    /**
     * 分页查询商机留资台账（列表联系手机/邮箱经 {@code @FieldSensitive} 动态脱敏，支持完整手机/邮箱精确检索）。
     *
     * @param query 筛选与分页参数
     * @return 分页线索列表
     */
    @SaCheckPermission("ext:portal:lead:list")
    @GetMapping("/leads/page")
    public Result<PageResult<PortalLeadPageItemVO>> pageLeads(PortalLeadPageQuery query) {
        return Result.success(leadAdminService.pageLeads(query));
    }

    /**
     * 查询单条商机留资完整详情（按 ADR-0007 返回明文手机/邮箱与完整不可篡改跟进时间线）。
     *
     * @param id 线索主键
     * @return 线索详情
     */
    @SaCheckPermission("ext:portal:lead:detail")
    @GetMapping("/leads/{id}")
    public Result<PortalLeadDetailVO> getLeadDetail(@PathVariable Long id) {
        return Result.success(leadAdminService.getLeadDetail(id));
    }

    /**
     * 跟进流转线索状态、指派本租户在职跟进人并只追加记录跟进日志。
     *
     * @param id      线索主键
     * @param request 跟进与指派参数
     * @return 更新后的线索详情
     */
    @SaCheckPermission("ext:portal:lead:follow")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.UPDATE, description = "跟进与指派门户留资线索")
    @PostMapping("/leads/{id}/follow")
    public Result<PortalLeadDetailVO> followLead(
            @PathVariable Long id,
            @Valid @RequestBody PortalLeadFollowRequest request
    ) {
        return Result.success(leadAdminService.followLead(id, request));
    }

    /**
     * 批量逻辑删除商机留资线索。
     *
     * @param ids 待删除线索主键列表
     * @return 空成功响应
     */
    @SaCheckPermission("ext:portal:lead:delete")
    @OperateLog(module = "门户管理", type = OperateTypeEnum.DELETE, description = "删除门户留资线索")
    @DeleteMapping("/leads/{ids}")
    public Result<Void> deleteLeads(@PathVariable List<Long> ids) {
        leadAdminService.deleteLeads(ids);
        return Result.success();
    }

    /**
     * Fesod 同步流式导出留资线索 Excel（联系列由 {@code @ExcelSensitive} 自动脱敏，硬上限 10,000 行）。
     *
     * @param query    筛选条件
     * @param response HTTP 响应对象
     */
    @SaCheckPermission("ext:portal:lead:export")
    @RateLimiter(limitType = LimitType.USER, key = "'portal:lead:export'", count = 10, time = 60)
    @OperateLog(module = "门户管理", type = OperateTypeEnum.EXPORT, description = "导出门户留资线索", excludeParams = {"phone", "email"}, saveResult = false)
    @GetMapping("/leads/export")
    public void exportLeads(PortalLeadPageQuery query, HttpServletResponse response) {
        PortalLeadAdminService.LeadExportContext context = leadAdminService.prepareExportContext(query);
        String filename = "门户留资线索_" + LocalDateTime.now().format(FILENAME_TIME_FORMATTER);
        ExcelWebUtil.exportStreaming(
                response,
                filename,
                "留资线索",
                PortalLeadExportVO.class,
                pageNum -> leadAdminService.pageLeadsForExport(context, pageNum, EXPORT_PAGE_SIZE)
        );
    }

    /**
     * 查询当前租户在职正常员工精简选项（供站点留资接收人与线索跟进人下拉选择，零直查 {@code sys_user} 表）。
     *
     * @param keyword 可选账号或昵称关键词
     * @param limit   返回条数上限（默认 50，最大 100）
     * @return 在职员工下拉选项列表
     */
    @SaCheckPermission(value = {
            "ext:portal:site:update",
            "ext:portal:lead:follow",
            "ext:portal:lead:list"
    }, mode = SaMode.OR)
    @GetMapping("/recipients")
    public Result<List<PortalRecipientOptionVO>> listRecipients(
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "limit", defaultValue = "50") int limit
    ) {
        return Result.success(leadAdminService.listRecipientOptions(keyword, limit));
    }
}
