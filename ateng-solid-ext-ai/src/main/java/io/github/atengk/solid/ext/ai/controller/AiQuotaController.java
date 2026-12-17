package io.github.atengk.solid.ext.ai.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.ai.quota.AiQuotaEnforcementService;
import io.github.atengk.solid.ext.ai.request.AiQuotaPolicyUpsertRequest;
import io.github.atengk.solid.ext.ai.support.AiOperatorContext;
import io.github.atengk.solid.ext.ai.vo.AiQuotaMySummaryVO;
import io.github.atengk.solid.ext.ai.vo.AiQuotaPolicyVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * AI 双层硬配额策略管理与本人配额概览控制器（路由前缀：{@code /admin/ext/ai/quotas}，零匿名访问）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/ai/quotas")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.ai", name = "enabled", havingValue = "true")
public class AiQuotaController {

    private final AiQuotaEnforcementService quotaEnforcementService;
    private final AiWebOperatorResolver operatorResolver;

    /**
     * 查询当前工作租户全部双层配额策略（含租户默认基线与用户覆盖特例）。
     *
     * @return 配额策略视图集合
     */
    @SaCheckPermission("ext:ai:quota:list")
    @GetMapping("/policies")
    public Result<List<AiQuotaPolicyVO>> listPolicies() {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(quotaEnforcementService.listPolicies(operator));
    }

    /**
     * 查询当前登录用户的个人及所属工作租户配额已用与限额概览。
     *
     * @param modelId 可选模型主键（非空时合并模型维度单用户限额）
     * @return 配额消耗概览视图
     */
    @SaCheckPermission("ext:ai:chat:use")
    @GetMapping("/my-summary")
    public Result<AiQuotaMySummaryVO> mySummary(@RequestParam(required = false) Long modelId) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(quotaEnforcementService.getMySummary(modelId, operator));
    }

    /**
     * 幂等新建或更新配额策略（支持全租户默认策略 {@code TENANT_DEFAULT} 与单用户覆盖策略 {@code USER_OVERRIDE}）。
     *
     * @param request 策略配置请求体
     * @return 更新后的策略视图
     */
    @SaCheckPermission("ext:ai:quota:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.UPDATE, description = "保存 AI 配额策略")
    @PutMapping("/policies")
    public Result<AiQuotaPolicyVO> upsertPolicy(@Valid @RequestBody AiQuotaPolicyUpsertRequest request) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(quotaEnforcementService.upsertPolicy(request, operator));
    }

    /**
     * 物理删除指定配额策略（彻底删除特例后即刻恢复租户默认基线，无唯一索引残留冲突）。
     *
     * @param id 策略主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:ai:quota:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.DELETE, description = "物理删除 AI 配额策略")
    @DeleteMapping("/policies/{id:\\d+}")
    public Result<Void> deletePolicy(@PathVariable Long id) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        quotaEnforcementService.deletePolicy(id, operator);
        return Result.success();
    }
}
