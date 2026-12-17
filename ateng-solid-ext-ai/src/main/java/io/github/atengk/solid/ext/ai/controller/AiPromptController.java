package io.github.atengk.solid.ext.ai.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.ai.request.AiPromptCloneRequest;
import io.github.atengk.solid.ext.ai.request.AiPromptCreateRequest;
import io.github.atengk.solid.ext.ai.request.AiPromptPageQuery;
import io.github.atengk.solid.ext.ai.request.AiPromptPromoteRequest;
import io.github.atengk.solid.ext.ai.request.AiPromptUpdateRequest;
import io.github.atengk.solid.ext.ai.service.AiPromptService;
import io.github.atengk.solid.ext.ai.support.AiOperatorContext;
import io.github.atengk.solid.ext.ai.vo.AiPromptOptionVO;
import io.github.atengk.solid.ext.ai.vo.AiPromptPageItemVO;
import io.github.atengk.solid.ext.ai.vo.AiPromptVersionVO;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 单表多行版本化提示词控制器（路由前缀：{@code /admin/ext/ai/prompts}，零匿名访问）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/ai/prompts")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.ai", name = "enabled", havingValue = "true")
public class AiPromptController {

    private final AiPromptService aiPromptService;
    private final AiWebOperatorResolver operatorResolver;

    /**
     * 按编码聚合分页查询当前工作租户与平台共享提示词列表及当前生效版本摘要。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:ai:prompt:list")
    @GetMapping("/page")
    public Result<PageResult<AiPromptPageItemVO>> page(@Valid AiPromptPageQuery query) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(aiPromptService.pagePrompts(query, operator));
    }

    /**
     * 查询指定提示词编码的全部历史版本列表（按版本号倒序）。
     *
     * @param code           提示词编码
     * @param platformShared 是否明确查询平台共享版本
     * @return 版本详情列表
     */
    @SaCheckPermission("ext:ai:prompt:list")
    @GetMapping("/{code}/versions")
    public Result<List<AiPromptVersionVO>> versions(
            @PathVariable String code,
            @RequestParam(required = false) Boolean platformShared
    ) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(aiPromptService.listVersions(code, platformShared, operator));
    }

    /**
     * 查询可用于企业助手绑定的启用提示词编码下拉选项。
     *
     * @return 启用提示词选项列表
     */
    @SaCheckPermission("ext:ai:assistant:manage")
    @GetMapping("/options")
    public Result<List<AiPromptOptionVO>> options() {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(aiPromptService.listOptions(operator));
    }

    /**
     * 新建提示词首个版本或为现有编码追加新递增版本。
     *
     * @param request 新建请求体
     * @return 创建后的版本详情视图
     */
    @SaCheckPermission("ext:ai:prompt:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.INSERT, description = "新建版本化提示词")
    @PostMapping
    public Result<AiPromptVersionVO> create(@Valid @RequestBody AiPromptCreateRequest request) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(aiPromptService.createPrompt(request, operator));
    }

    /**
     * 编辑指定草稿/灰度版本正文或变量定义与备注状态。
     *
     * @param id      版本主键
     * @param request 更新请求体
     * @return 更新后的版本详情视图
     */
    @SaCheckPermission("ext:ai:prompt:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.UPDATE, description = "更新版本化提示词")
    @PutMapping("/{id:\\d+}")
    public Result<AiPromptVersionVO> update(
            @PathVariable Long id,
            @Valid @RequestBody AiPromptUpdateRequest request
    ) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(aiPromptService.updatePrompt(id, request, operator));
    }

    /**
     * 一键将指定草稿或历史版本发版切流为唯一 {@code PROD} 或 {@code CANARY}。
     *
     * @param id      版本主键
     * @param request 切流请求体
     * @return 切流后的版本详情视图
     */
    @SaCheckPermission("ext:ai:prompt:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.UPDATE, description = "发布或回滚提示词版本")
    @PostMapping("/{id:\\d+}/promote")
    public Result<AiPromptVersionVO> promote(
            @PathVariable Long id,
            @Valid @RequestBody(required = false) AiPromptPromoteRequest request
    ) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(aiPromptService.promotePrompt(id, request, operator));
    }

    /**
     * 一键克隆平台共享提示词至本租户生成独立版本副本。
     *
     * @param id      平台共享版本主键
     * @param request 克隆请求参数
     * @return 克隆后在本租户落地的版本详情视图
     */
    @SaCheckPermission("ext:ai:prompt:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.INSERT, description = "克隆平台共享提示词")
    @PostMapping("/{id:\\d+}/clone")
    public Result<AiPromptVersionVO> clonePrompt(
            @PathVariable Long id,
            @Valid @RequestBody(required = false) AiPromptCloneRequest request
    ) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(aiPromptService.clonePrompt(id, request, operator));
    }

    /**
     * 删除指定提示词版本（{@code DRAFT} 物理删除防碰撞，被启用助手绑定的编码禁止删空全部版本）。
     *
     * @param id 版本主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:ai:prompt:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.DELETE, description = "删除提示词版本")
    @DeleteMapping("/{id:\\d+}")
    public Result<Void> delete(@PathVariable Long id) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        aiPromptService.deletePrompt(id, operator);
        return Result.success();
    }
}
