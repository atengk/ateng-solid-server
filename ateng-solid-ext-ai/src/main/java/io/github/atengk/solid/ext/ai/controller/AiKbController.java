package io.github.atengk.solid.ext.ai.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.ai.request.AiKbCreateRequest;
import io.github.atengk.solid.ext.ai.request.AiKbPageQuery;
import io.github.atengk.solid.ext.ai.request.AiKbRebuildRequest;
import io.github.atengk.solid.ext.ai.request.AiKbSearchTestRequest;
import io.github.atengk.solid.ext.ai.request.AiKbUpdateRequest;
import io.github.atengk.solid.ext.ai.service.AiKbService;
import io.github.atengk.solid.ext.ai.support.AiOperatorContext;
import io.github.atengk.solid.ext.ai.vo.AiKbDetailVO;
import io.github.atengk.solid.ext.ai.vo.AiKbOptionVO;
import io.github.atengk.solid.ext.ai.vo.AiKbPageItemVO;
import io.github.atengk.solid.ext.ai.vo.AiKbSearchTestVO;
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
 * AI 知识库生命周期、双模存储与索引版本原子重建控制器（路由前缀：{@code /admin/ext/ai/kbs}，零匿名访问）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/ai/kbs")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.ai", name = "enabled", havingValue = "true")
public class AiKbController {

    private final AiKbService kbService;
    private final AiWebOperatorResolver operatorResolver;

    /**
     * 分页查询当前工作租户与调用人有权访问的知识库列表。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:ai:kb:list")
    @GetMapping("/page")
    public Result<PageResult<AiKbPageItemVO>> page(@Valid AiKbPageQuery query) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(kbService.pageKbs(query, operator));
    }

    /**
     * 查询当前调用人可见且启用的知识库下拉选项（含检索模式与向量维度快照）。
     *
     * @return 可用知识库选项列表
     */
    @SaCheckPermission("ext:ai:assistant:manage")
    @GetMapping("/options")
    public Result<List<AiKbOptionVO>> options() {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(kbService.listKbOptions(operator));
    }

    /**
     * 查询单个可见知识库详情及容量指标。
     *
     * @param id 知识库主键
     * @return 知识库详情视图
     */
    @SaCheckPermission("ext:ai:kb:list")
    @GetMapping("/{id:\\d+}")
    public Result<AiKbDetailVO> detail(@PathVariable Long id) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(kbService.getKbDetail(id, operator));
    }

    /**
     * 新建知识库并锁定检索模式、嵌入模型与维度快照（严禁跨租户共享）。
     *
     * @param request 新建请求体
     * @return 知识库详情视图
     */
    @SaCheckPermission("ext:ai:kb:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.INSERT, description = "新建知识库")
    @PostMapping
    public Result<AiKbDetailVO> create(@Valid @RequestBody AiKbCreateRequest request) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(kbService.createKb(request, operator));
    }

    /**
     * 编辑知识库常规属性与可见范围（严禁就地改换检索模式、嵌入模型或向量维度）。
     *
     * @param id      知识库主键
     * @param request 更新请求体
     * @return 更新后的知识库详情视图
     */
    @SaCheckPermission("ext:ai:kb:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.UPDATE, description = "编辑知识库")
    @PutMapping("/{id:\\d+}")
    public Result<AiKbDetailVO> update(
            @PathVariable Long id,
            @Valid @RequestBody AiKbUpdateRequest request
    ) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(kbService.updateKb(id, request, operator));
    }

    /**
     * 触发知识库异步换模或索引全量重建（写入下一索引版本后原子切换激活）。
     *
     * @param id      知识库主键
     * @param request 重建目标参数（可空）
     * @return 进入重建状态后的知识库详情视图
     */
    @SaCheckPermission("ext:ai:kb:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.UPDATE, description = "重建知识库索引版本")
    @PostMapping("/{id:\\d+}/rebuild")
    public Result<AiKbDetailVO> rebuild(
            @PathVariable Long id,
            @Valid @RequestBody(required = false) AiKbRebuildRequest request
    ) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(kbService.rebuildKb(id, request, operator));
    }

    /**
     * 批量软删知识库并异步回收切片、Milvus 向量与归档原文件。
     *
     * @param ids 逗号分隔的知识库主键串
     * @return 空成功响应
     */
    @SaCheckPermission("ext:ai:kb:manage")
    @OperateLog(module = "AI 中心", type = OperateTypeEnum.DELETE, description = "删除知识库")
    @DeleteMapping("/{ids}")
    public Result<Void> delete(@PathVariable String ids) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        kbService.deleteKbs(ids, operator);
        return Result.success();
    }

    /**
     * 单知识库召回命中测试（支持临时指定可见 RERANK 模型对比精排结果）。
     *
     * @param id      知识库主键
     * @param request 测试检索请求体
     * @return 命中片段与耗时明细
     */
    @SaCheckPermission("ext:ai:kb:list")
    @PostMapping("/{id:\\d+}/search-test")
    public Result<AiKbSearchTestVO> searchTest(
            @PathVariable Long id,
            @Valid @RequestBody AiKbSearchTestRequest request
    ) {
        AiOperatorContext operator = operatorResolver.resolveCurrentOperator();
        return Result.success(kbService.searchTest(id, request, operator));
    }
}
