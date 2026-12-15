package io.github.atengk.solid.ext.workflow.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.workflow.request.WorkflowDefinitionPageQuery;
import io.github.atengk.solid.ext.workflow.request.WorkflowSaveDraftRequest;
import io.github.atengk.solid.ext.workflow.request.WorkflowValidateDefinitionRequest;
import io.github.atengk.solid.ext.workflow.service.WorkflowDefinitionManageService;
import io.github.atengk.solid.ext.workflow.support.WorkflowOperatorContext;
import io.github.atengk.solid.ext.workflow.vo.WorkflowDefinitionVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowDefinitionVersionVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowPresetVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowRecipientOptionsVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowServiceHandlerVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowValidationVO;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 流程定义设计器治理、预设模板、服务处理器白名单发现及统一选人非敏感选项控制器。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Validated
@RestController
@RequestMapping("/admin/ext/workflow")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.workflow", name = "enabled", havingValue = "true")
public class WorkflowDefinitionController {

    private final WorkflowWebOperatorResolver operatorResolver;
    private final WorkflowDefinitionManageService definitionManageService;

    /**
     * 发现服务端已注册白名单 {@code SERVICE_TASK} 处理器元数据列表。
     *
     * @return 处理器元数据列表
     */
    @SaCheckPermission("ext:workflow:definition")
    @GetMapping("/service-handlers")
    public Result<List<WorkflowServiceHandlerVO>> serviceHandlers() {
        operatorResolver.resolveCurrentOperator();
        return Result.success(definitionManageService.listServiceHandlers());
    }

    /**
     * 获取内置只读示范预设流程模板列表。
     *
     * @return 预设模板列表
     */
    @SaCheckPermission("ext:workflow:definition")
    @GetMapping("/definitions/presets")
    public Result<List<WorkflowPresetVO>> presets() {
        operatorResolver.resolveCurrentOperator();
        return Result.success(definitionManageService.listPresets());
    }

    /**
     * 分页查询当前工作租户流程定义列表。
     *
     * @param query 分页与筛选参数
     * @return 流程定义分页结果
     */
    @SaCheckPermission("ext:workflow:definition")
    @GetMapping("/definitions/page")
    public Result<PageResult<WorkflowDefinitionVO>> page(@Valid WorkflowDefinitionPageQuery query) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(definitionManageService.pageDefinitions(operator, query));
    }

    /**
     * 查询指定流程定义及当前草稿详情。
     *
     * @param processKey 流程唯一编码
     * @return 流程定义视图对象
     */
    @SaCheckPermission("ext:workflow:definition")
    @GetMapping("/definitions/{processKey}")
    public Result<WorkflowDefinitionVO> detail(@PathVariable String processKey) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(definitionManageService.getDefinition(operator, processKey));
    }

    /**
     * 查询指定流程定义的全部不可变已发布历史版本列表。
     *
     * @param processKey 流程唯一编码
     * @return 版本快照列表
     */
    @SaCheckPermission("ext:workflow:definition")
    @GetMapping("/definitions/{processKey}/versions")
    public Result<List<WorkflowDefinitionVersionVO>> versions(@PathVariable String processKey) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(definitionManageService.listVersions(operator, processKey));
    }

    /**
     * 查询指定不可变发布版本详情快照（含全局 {@code spelEnabled} 能力标记）。
     *
     * @param processKey 流程唯一编码
     * @param versionNo  发布版本号
     * @return 版本快照详情
     */
    @SaCheckPermission("ext:workflow:definition")
    @GetMapping("/definitions/{processKey}/versions/{versionNo:\\d+}")
    public Result<WorkflowDefinitionVersionVO> versionDetail(
            @PathVariable String processKey,
            @PathVariable Integer versionNo
    ) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(definitionManageService.getVersion(operator, processKey, versionNo));
    }

    /**
     * 干跑全量校验流程图结构、规范表单 14+3 白名单、权限矩阵、字节上限、处理器白名单与 SpEL 守卫。
     *
     * @param request 待校验定义负载
     * @return 校验诊断结果
     */
    @SaCheckPermission("ext:workflow:definition")
    @PostMapping("/definitions/validate")
    public Result<WorkflowValidationVO> validate(@Valid @RequestBody WorkflowValidateDefinitionRequest request) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(definitionManageService.validateDefinition(operator, request));
    }

    /**
     * 保存或更新流程定义草稿（支持携带乐观锁 {@code version} 校验）。
     *
     * @param request 草稿保存参数
     * @return 更新后的流程定义视图
     */
    @OperateLog(module = "审批工作流", type = OperateTypeEnum.UPDATE, description = "保存流程定义草稿")
    @SaCheckPermission("ext:workflow:definition")
    @PostMapping("/definitions/draft")
    public Result<WorkflowDefinitionVO> saveDraft(@Valid @RequestBody WorkflowSaveDraftRequest request) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(definitionManageService.saveDraft(operator, request));
    }

    /**
     * 全量强校验后发布流程定义生成不可变版本快照。
     *
     * @param processKey 流程唯一编码
     * @return 新发布的不可变版本快照
     */
    @OperateLog(module = "审批工作流", type = OperateTypeEnum.UPDATE, description = "发布流程定义版本")
    @SaCheckPermission("ext:workflow:publish")
    @PostMapping("/definitions/{processKey}/publish")
    public Result<WorkflowDefinitionVersionVO> publish(@PathVariable String processKey) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(definitionManageService.publishDefinition(operator, processKey));
    }

    /**
     * 挂起已发布的流程定义。
     *
     * @param processKey 流程唯一编码
     * @return 更新后的流程定义视图
     */
    @OperateLog(module = "审批工作流", type = OperateTypeEnum.UPDATE, description = "挂起流程定义")
    @SaCheckPermission("ext:workflow:publish")
    @PutMapping("/definitions/{processKey}/suspend")
    public Result<WorkflowDefinitionVO> suspend(@PathVariable String processKey) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(definitionManageService.suspendDefinition(operator, processKey));
    }

    /**
     * 恢复已挂起的流程定义。
     *
     * @param processKey 流程唯一编码
     * @return 更新后的流程定义视图
     */
    @OperateLog(module = "审批工作流", type = OperateTypeEnum.UPDATE, description = "恢复流程定义")
    @SaCheckPermission("ext:workflow:publish")
    @PutMapping("/definitions/{processKey}/resume")
    public Result<WorkflowDefinitionVO> resume(@PathVariable String processKey) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(definitionManageService.resumeDefinition(operator, processKey));
    }

    /**
     * 软删除流程定义（存在在途活跃或退回待重提实例时拦截 {@code 65009}）。
     *
     * @param processKey 流程唯一编码
     * @return 空成功响应
     */
    @OperateLog(module = "审批工作流", type = OperateTypeEnum.DELETE, description = "删除流程定义")
    @SaCheckPermission("ext:workflow:definition")
    @DeleteMapping("/definitions/{processKey}")
    public Result<Void> delete(@PathVariable String processKey) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        definitionManageService.deleteDefinition(operator, processKey);
        return Result.success();
    }

    /**
     * 聚合查询当前工作租户非敏感选人选项（部门树含负责人、角色及关键字人员检索，无手机号/邮箱外泄）。
     *
     * @param keyword 可选人员筛选关键字
     * @param limit   人员最大返回数量
     * @return 统一选人非敏感选项视图
     */
    @SaCheckPermission(
            value = {"ext:workflow:definition", "ext:workflow:start", "ext:workflow:approve", "ext:workflow:intervene"},
            mode = SaMode.OR
    )
    @GetMapping("/recipients/options")
    public Result<WorkflowRecipientOptionsVO> recipientOptions(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer limit
    ) {
        WorkflowOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(definitionManageService.getRecipientOptions(operator, keyword, limit));
    }
}
