package io.github.atengk.solid.ext.ai.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.ai.request.AiAssistantCreateRequest;
import io.github.atengk.solid.ext.ai.request.AiAssistantPageQuery;
import io.github.atengk.solid.ext.ai.request.AiAssistantUpdateRequest;
import io.github.atengk.solid.ext.ai.request.AiStatusUpdateRequest;
import io.github.atengk.solid.ext.ai.service.AiAssistantService;
import io.github.atengk.solid.ext.ai.support.AiOperatorContext;
import io.github.atengk.solid.ext.ai.vo.AiAssistantAvailableVO;
import io.github.atengk.solid.ext.ai.vo.AiAssistantDetailVO;
import io.github.atengk.solid.ext.ai.vo.AiAssistantPageItemVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 企业 AI 助手管理与工作台可用清单控制器（路由前缀：{@code /admin/ext/ai/assistants}，零匿名访问）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/ai/assistants")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.ai", name = "enabled", havingValue = "true")
public class AiAssistantController {

    private final AiAssistantService assistantService;
    private final AiWebOperatorResolver operatorResolver;

    /**
     * 分页查询企业助手管理列表（首访自动懒初始化内置通用助手）。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:ai:assistant:list")
    @GetMapping("/page")
    public Result<PageResult<AiAssistantPageItemVO>> page(@Valid AiAssistantPageQuery query) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(assistantService.pageAssistants(query, operator));
    }

    /**
     * 查询当前登录用户在智能对话工作台可见可用的启用企业助手列表（含开场白与推荐提问）。
     *
     * @return 可用助手集合
     */
    @SaCheckPermission("ext:ai:chat:use")
    @GetMapping("/available")
    public Result<List<AiAssistantAvailableVO>> available() {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(assistantService.listAvailableAssistants(operator));
    }

    /**
     * 查询单个企业助手详情视图。
     *
     * @param id 助手主键
     * @return 助手详情视图
     */
    @SaCheckPermission("ext:ai:assistant:list")
    @GetMapping("/{id:\\d+}")
    public Result<AiAssistantDetailVO> detail(@PathVariable Long id) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(assistantService.getAssistantDetail(id, operator));
    }

    /**
     * 新建企业 AI 助手（严检绑定知识库可见性与非私有助手禁绑私有知识库防线）。
     *
     * @param request 新建请求体
     * @return 创建后的助手详情视图
     */
    @SaCheckPermission("ext:ai:assistant:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.INSERT, description = "新建企业 AI 助手")
    @PostMapping
    public Result<AiAssistantDetailVO> create(@Valid @RequestBody AiAssistantCreateRequest request) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(assistantService.createAssistant(request, operator));
    }

    /**
     * 编辑企业 AI 助手（禁止篡改内置通用助手编码）。
     *
     * @param id      助手主键
     * @param request 更新请求体
     * @return 更新后的助手详情视图
     */
    @SaCheckPermission("ext:ai:assistant:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.UPDATE, description = "编辑企业 AI 助手")
    @PutMapping("/{id:\\d+}")
    public Result<AiAssistantDetailVO> update(
            @PathVariable Long id,
            @Valid @RequestBody AiAssistantUpdateRequest request
    ) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(assistantService.updateAssistant(id, request, operator));
    }

    /**
     * 切换企业 AI 助手启用/停用状态。
     *
     * @param id      助手主键
     * @param request 状态请求体
     * @return 更新后的助手详情视图
     */
    @SaCheckPermission("ext:ai:assistant:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.UPDATE, description = "切换企业 AI 助手状态")
    @PutMapping("/{id:\\d+}/status")
    public Result<AiAssistantDetailVO> updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody AiStatusUpdateRequest request
    ) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(assistantService.updateStatus(id, request, operator));
    }

    /**
     * 批量软删企业助手（禁止删除内置通用助手）。
     *
     * @param ids 逗号分隔的主键串
     * @return 空成功响应
     */
    @SaCheckPermission("ext:ai:assistant:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.DELETE, description = "删除企业 AI 助手")
    @DeleteMapping("/{ids}")
    public Result<Void> delete(@PathVariable String ids) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        assistantService.deleteAssistants(ids, operator);
        return Result.success();
    }
}
