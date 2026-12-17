package io.github.atengk.solid.ext.ai.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.solid.ext.ai.audit.AiAuditService;
import io.github.atengk.solid.ext.ai.request.AiAuditLogPageQuery;
import io.github.atengk.solid.ext.ai.request.AiAuditSummaryQuery;
import io.github.atengk.solid.ext.ai.support.AiOperatorContext;
import io.github.atengk.solid.ext.ai.vo.AiAuditLogVO;
import io.github.atengk.solid.ext.ai.vo.AiAuditSummaryVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * AI 调用永久脱敏只读审计日志与用量统计控制器（路由前缀：{@code /admin/ext/ai/audit}，零匿名访问、严禁删改接口）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/ai/audit")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.ai", name = "enabled", havingValue = "true")
public class AiAuditController {

    private final AiAuditService auditService;
    private final AiWebOperatorResolver operatorResolver;

    /**
     * 只读分页查询当前工作租户 AI 调用脱敏审计流水。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:ai:audit:list")
    @GetMapping("/logs/page")
    public Result<PageResult<AiAuditLogVO>> pageLogs(@Valid AiAuditLogPageQuery query) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(auditService.pageLogs(query, operator));
    }

    /**
     * 查询当前工作租户 AI 调用统计汇总（总次数、Token 消耗及估算费用）。
     *
     * @param query 统计筛选条件
     * @return 汇总统计视图
     */
    @SaCheckPermission("ext:ai:audit:list")
    @GetMapping("/summary")
    public Result<AiAuditSummaryVO> summary(@Valid AiAuditSummaryQuery query) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(auditService.getSummary(query, operator));
    }
}
