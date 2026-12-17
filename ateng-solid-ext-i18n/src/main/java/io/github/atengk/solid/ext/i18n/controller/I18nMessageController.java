package io.github.atengk.solid.ext.i18n.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.i18n.request.I18nMessageCreateRequest;
import io.github.atengk.solid.ext.i18n.request.I18nMessagePageQuery;
import io.github.atengk.solid.ext.i18n.request.I18nMessageUpdateRequest;
import io.github.atengk.solid.ext.i18n.request.I18nMessageUpsertRequest;
import io.github.atengk.solid.ext.i18n.service.I18nMessageService;
import io.github.atengk.solid.ext.i18n.support.I18nOperatorContext;
import io.github.atengk.solid.ext.i18n.vo.I18nMessageDetailVO;
import io.github.atengk.solid.ext.i18n.vo.I18nMessageMergedVO;
import io.github.atengk.solid.ext.i18n.vo.I18nMissingSummaryVO;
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

/**
 * 动态多语言词条双视角治理与增量维护控制器（路由前缀：{@code /admin/ext/i18n/messages}）。
 *
 * <p>为平台端与普通租户管理员提供双视角合并分页视图、未译摘要统计、行内幂等补译/覆写及物理删除还原基线能力；
 * 严格隔离平台基线与跨租户观察态，防止越权变更。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/i18n/messages")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.i18n", name = "enabled", havingValue = "true")
public class I18nMessageController {

    private final I18nMessageService messageService;
    private final I18nWebOperatorResolver operatorResolver;

    /**
     * 分页查询目标语种词条的双视角合并视图（支持来源、缺失状态、分类、状态与关键词过滤）。
     *
     * @param query 分页与多维筛选参数
     * @return 双视角合并视图分页结果
     */
    @SaCheckPermission("ext:i18n:message-list")
    @GetMapping("/page")
    public Result<PageResult<I18nMessageMergedVO>> page(@Valid I18nMessagePageQuery query) {
        I18nOperatorContext operator = operatorResolver.resolveRequiredOperator();
        return Result.success(messageService.pageMergedMessages(query, operator));
    }

    /**
     * 统计目标语种相对基准语种的未译或空白词条摘要数量（按总览与分类维度聚合）。
     *
     * @param targetLocale 目标校验语种标签（为空时回退平台默认语种）
     * @param baseLocale   基准对照语种标签（为空时回退平台默认语种）
     * @return 未译摘要统计视图
     */
    @SaCheckPermission("ext:i18n:message-list")
    @GetMapping("/missing-summary")
    public Result<I18nMissingSummaryVO> missingSummary(
            @RequestParam(value = "targetLocale", required = false) String targetLocale,
            @RequestParam(value = "baseLocale", required = false) String baseLocale
    ) {
        I18nOperatorContext operator = operatorResolver.resolveRequiredOperator();
        return Result.success(messageService.getMissingSummary(targetLocale, baseLocale, operator));
    }

    /**
     * 查询单条词条物理记录详情。
     *
     * @param id 词条物理主键
     * @return 词条详情视图
     */
    @SaCheckPermission("ext:i18n:message-list")
    @GetMapping("/{id}")
    public Result<I18nMessageDetailVO> detail(@PathVariable("id") Long id) {
        I18nOperatorContext operator = operatorResolver.resolveRequiredOperator();
        return Result.success(messageService.getMessageDetail(id, operator));
    }

    /**
     * 新增多语言词条（在当前操作作用域所属租户空间写入，平台默认租户需处于非观察态）。
     *
     * @param request 新增词条载荷
     * @return 新建词条物理主键
     */
    @SaCheckPermission("ext:i18n:message-create")
    @OperateLog(module = "多语言管理", type = OperateTypeEnum.INSERT, description = "新增多语言词条")
    @PostMapping
    public Result<Long> create(@Valid @RequestBody I18nMessageCreateRequest request) {
        I18nOperatorContext operator = operatorResolver.resolveRequiredOperator();
        return Result.success(messageService.createMessage(request, operator));
    }

    /**
     * 按物理主键修改词条译文、状态或备注（严禁通过本接口越权修改平台基线或跨租户观察态数据）。
     *
     * @param id      词条物理主键
     * @param request 更新词条载荷
     * @return 空成功响应
     */
    @SaCheckPermission("ext:i18n:message-update")
    @OperateLog(module = "多语言管理", type = OperateTypeEnum.UPDATE, description = "修改多语言词条")
    @PutMapping("/{id}")
    public Result<Void> update(
            @PathVariable("id") Long id,
            @Valid @RequestBody I18nMessageUpdateRequest request
    ) {
        I18nOperatorContext operator = operatorResolver.resolveRequiredOperator();
        messageService.updateMessage(id, request, operator);
        return Result.success();
    }

    /**
     * 行内补译或租户一键覆写幂等保存（存在对应作用域记录则更新，不存在则插入，禁止改写平台基线）。
     *
     * @param request 幂等保存载荷
     * @return 生效记录物理主键
     */
    @SaCheckPermission(value = {"ext:i18n:message-update", "ext:i18n:message-create"}, mode = SaMode.OR)
    @OperateLog(module = "多语言管理", type = OperateTypeEnum.UPDATE, description = "行内补译或覆写多语言词条")
    @PutMapping("/upsert")
    public Result<Long> upsert(@Valid @RequestBody I18nMessageUpsertRequest request) {
        I18nOperatorContext operator = operatorResolver.resolveRequiredOperator();
        return Result.success(messageService.upsertMessage(request, operator));
    }

    /**
     * 物理删除词条或批量还原租户覆写记录至平台基线（支持逗号分隔多主键，单批不超过 100 条）。
     *
     * @param ids 逗号分隔的物理主键串
     * @return 空成功响应
     */
    @SaCheckPermission("ext:i18n:message-delete")
    @OperateLog(module = "多语言管理", type = OperateTypeEnum.DELETE, description = "物理删除多语言词条或还原租户覆写")
    @DeleteMapping("/{ids}")
    public Result<Void> delete(@PathVariable("ids") String ids) {
        I18nOperatorContext operator = operatorResolver.resolveRequiredOperator();
        messageService.deleteMessages(ids, operator);
        return Result.success();
    }
}
