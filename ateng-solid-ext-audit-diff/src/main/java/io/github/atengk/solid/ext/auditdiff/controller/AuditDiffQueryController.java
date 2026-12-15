package io.github.atengk.solid.ext.auditdiff.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.solid.ext.auditdiff.request.AuditDiffPageQuery;
import io.github.atengk.solid.ext.auditdiff.service.AuditDiffQueryService;
import io.github.atengk.solid.ext.auditdiff.vo.AuditDiffBizTypeVO;
import io.github.atengk.solid.ext.auditdiff.vo.AuditDiffDetailVO;
import io.github.atengk.solid.ext.auditdiff.vo.AuditDiffSummaryVO;
import io.github.atengk.solid.ext.auditdiff.vo.AuditDiffTraceListVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 字段级数据变更 Diff 审计严格只读控制器（路由前缀：{@code /admin/ext/audit-diff}）。
 * <p>
 * 全部端点均要求管理端登录并持有 {@code ext:audit-diff:list} 权限，物理不暴露任何导出、新增、修改或删除接口。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Validated
@RestController
@RequestMapping("/admin/ext/audit-diff")
@SaCheckLogin
@SaCheckPermission("ext:audit-diff:list")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.audit-diff", name = "enabled", havingValue = "true")
public class AuditDiffQueryController {

    private final AuditDiffQueryService auditDiffQueryService;

    /**
     * 分页检索当前工作租户的字段变更审计摘要列表。
     *
     * @param query 分页与筛选参数
     * @return 标准分页摘要结果
     */
    @GetMapping("/page")
    public Result<PageResult<AuditDiffSummaryVO>> page(@Valid AuditDiffPageQuery query) {
        return Result.success(auditDiffQueryService.page(query));
    }

    /**
     * 查询单条字段变更审计详情。
     *
     * @param id 变更审计记录主键
     * @return 变更审计完整详情
     */
    @GetMapping("/{id:\\d+}")
    public Result<AuditDiffDetailVO> detail(@PathVariable Long id) {
        return Result.success(auditDiffQueryService.getDetail(id));
    }

    /**
     * 按链路追踪标识聚合查询当前工作租户的关联变更明细。
     *
     * @param traceId 链路追踪标识（Query 参数传入以兼容冒号字符）
     * @param limit   可选返回条数上限（默认 20，最大不超过配置上限）
     * @return 按时间升序排列的关联变更集合与总数
     */
    @GetMapping("/by-trace")
    public Result<AuditDiffTraceListVO> byTrace(
            @RequestParam(value = "traceId", required = false) String traceId,
            @RequestParam(value = "limit", required = false) Integer limit
    ) {
        return Result.success(auditDiffQueryService.listByTrace(traceId, limit));
    }

    /**
     * 查询已注册的所有字段变更审计业务类型清单（含内核 10 项与二开扩展类型）。
     *
     * @return 业务类型下拉选项列表
     */
    @GetMapping("/biz-types")
    public Result<List<AuditDiffBizTypeVO>> bizTypes() {
        return Result.success(auditDiffQueryService.listBizTypes());
    }
}
