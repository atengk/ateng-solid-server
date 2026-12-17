package io.github.atengk.solid.ext.ai.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.ai.request.AiModelCreateRequest;
import io.github.atengk.solid.ext.ai.request.AiModelPageQuery;
import io.github.atengk.solid.ext.ai.request.AiModelUpdateRequest;
import io.github.atengk.solid.ext.ai.request.AiStatusUpdateRequest;
import io.github.atengk.solid.ext.ai.service.AiModelService;
import io.github.atengk.solid.ext.ai.support.AiOperatorContext;
import io.github.atengk.solid.ext.ai.vo.AiModelDetailVO;
import io.github.atengk.solid.ext.ai.vo.AiModelOptionVO;
import io.github.atengk.solid.ext.ai.vo.AiModelPageItemVO;
import io.github.atengk.solid.ext.ai.vo.AiModelTestResultVO;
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
 * AI 模型加密托管控制器（路由前缀：{@code /admin/ext/ai/models}，零匿名访问）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/ai/models")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.ai", name = "enabled", havingValue = "true")
public class AiModelController {

    private final AiModelService aiModelService;
    private final AiWebOperatorResolver operatorResolver;

    /**
     * 分页查询可见 AI 模型（含本租户与平台只读共享模型，仅出掩码与存在标识）。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:ai:model:list")
    @GetMapping("/page")
    public Result<PageResult<AiModelPageItemVO>> page(@Valid AiModelPageQuery query) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(aiModelService.pageModels(query, operator));
    }

    /**
     * 按模型类型查询启用且可见的模型轻量选项（含维度与参考单价，零凭据）。
     *
     * @param modelType 可选模型类型筛选（CHAT / EMBEDDING / RERANK）
     * @return 启用模型轻量选项列表
     */
    @SaCheckPermission(
            value = {"ext:ai:chat:use", "ext:ai:kb:manage", "ext:ai:assistant:manage"},
            mode = SaMode.OR
    )
    @GetMapping("/options")
    public Result<List<AiModelOptionVO>> options(@RequestParam(required = false) String modelType) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(aiModelService.listModelOptions(modelType, operator));
    }

    /**
     * 查询单个可见模型详情（仅返 {@code apiKeyMasked} 与 {@code customHeaderKeys}，绝不回传明文凭据）。
     *
     * @param id 模型主键
     * @return 模型详情视图
     */
    @SaCheckPermission("ext:ai:model:list")
    @GetMapping("/{id:\\d+}")
    public Result<AiModelDetailVO> detail(@PathVariable Long id) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(aiModelService.getModelDetail(id, operator));
    }

    /**
     * 新建 AI 模型并加密托管凭据（操作日志自动排密 {@code apiKey}/{@code customHeaders}）。
     *
     * @param request 新建请求体
     * @return 模型详情视图
     */
    @SaCheckPermission("ext:ai:model:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.INSERT, description = "新建 AI 模型")
    @PostMapping
    public Result<AiModelDetailVO> create(@Valid @RequestBody AiModelCreateRequest request) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(aiModelService.createModel(request, operator));
    }

    /**
     * 编辑既有 AI 模型（只写掩码留空保留原密文，禁止编辑平台共享模型）。
     *
     * @param id      模型主键
     * @param request 更新请求体
     * @return 更新后的模型详情视图
     */
    @SaCheckPermission("ext:ai:model:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.UPDATE, description = "编辑 AI 模型")
    @PutMapping("/{id:\\d+}")
    public Result<AiModelDetailVO> update(
            @PathVariable Long id,
            @Valid @RequestBody AiModelUpdateRequest request
    ) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(aiModelService.updateModel(id, request, operator));
    }

    /**
     * 切换 AI 模型启用/停用状态并广播集群连接池驱逐。
     *
     * @param id      模型主键
     * @param request 状态更新请求体
     * @return 更新后的模型详情视图
     */
    @SaCheckPermission("ext:ai:model:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.UPDATE, description = "切换 AI 模型启停状态")
    @PutMapping("/{id:\\d+}/status")
    public Result<AiModelDetailVO> updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody AiStatusUpdateRequest request
    ) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(aiModelService.updateStatus(id, request, operator));
    }

    /**
     * 批量软删 AI 模型（存在知识库/助手/配额引用时拒绝删除）。
     *
     * @param ids      逗号分隔的模型主键串
     * @return 空成功响应
     */
    @SaCheckPermission("ext:ai:model:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.DELETE, description = "删除 AI 模型")
    @DeleteMapping("/{ids}")
    public Result<Void> delete(@PathVariable String ids) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        aiModelService.deleteModels(ids, operator);
        return Result.success();
    }

    /**
     * 仅对已落库且有权管理的模型 ID 发起最小受限连通性探活（强限 10 秒超时，严禁接收任意未存 URL）。
     *
     * @param id 已保存模型主键
     * @return 探活结果视图
     */
    @SaCheckPermission("ext:ai:model:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.OTHER, description = "探测已保存 AI 模型连通性")
    @PostMapping("/{id:\\d+}/test")
    public Result<AiModelTestResultVO> test(@PathVariable Long id) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(aiModelService.testModel(id, operator));
    }
}
