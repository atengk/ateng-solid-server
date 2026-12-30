package io.github.atengk.solid.ext.workflow.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.workflow.request.WorkflowApprovalPhraseSaveRequest;
import io.github.atengk.solid.ext.workflow.service.WorkflowApprovalPhraseService;
import io.github.atengk.solid.ext.workflow.support.WorkflowOperatorContext;
import io.github.atengk.solid.ext.workflow.vo.WorkflowApprovalPhraseListVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowApprovalPhraseVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 审批工作流个人常用审批语维护控制器（路由前缀：{@code /admin/ext/workflow/phrases}）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Validated
@RestController
@RequestMapping("/admin/ext/workflow/phrases")
@SaCheckLogin
@SaCheckPermission("ext:workflow:approve")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.workflow", name = "enabled", havingValue = "true")
public class WorkflowApprovalPhraseController {

    private final WorkflowWebOperatorResolver operatorResolver;
    private final WorkflowApprovalPhraseService approvalPhraseService;

    /**
     * 查询系统内置默认常用审批语与个人自定义常用审批语列表。
     *
     * @return 常用审批语聚合视图
     */
    @GetMapping
    public Result<WorkflowApprovalPhraseListVO> list() {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(approvalPhraseService.listPhrases(operator));
    }

    /**
     * 新增一条个人常用审批语（单用户上限 20 条）。
     *
     * @param request 新增请求体
     * @return 新建常用语视图
     */
    @OperateLog(module = "审批工作流", type = OperateTypeEnum.INSERT, description = "新增个人常用审批语")
    @PostMapping
    public Result<WorkflowApprovalPhraseVO> create(@Valid @RequestBody WorkflowApprovalPhraseSaveRequest request) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(approvalPhraseService.createPhrase(operator, request));
    }

    /**
     * 修改本人名下的常用审批语。
     *
     * @param id      常用语主键
     * @param request 修改请求体
     * @return 更新后的常用语视图
     */
    @OperateLog(module = "审批工作流", type = OperateTypeEnum.UPDATE, description = "修改个人常用审批语")
    @PutMapping("/{id:\\d+}")
    public Result<WorkflowApprovalPhraseVO> update(
            @PathVariable Long id,
            @Valid @RequestBody WorkflowApprovalPhraseSaveRequest request
    ) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(approvalPhraseService.updatePhrase(operator, id, request));
    }

    /**
     * 删除本人名下的常用审批语。
     *
     * @param id 常用语主键
     * @return 空成功响应
     */
    @OperateLog(module = "审批工作流", type = OperateTypeEnum.DELETE, description = "删除个人常用审批语")
    @DeleteMapping("/{id:\\d+}")
    public Result<Void> delete(@PathVariable Long id) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        approvalPhraseService.deletePhrase(operator, id);
        return Result.success();
    }
}
