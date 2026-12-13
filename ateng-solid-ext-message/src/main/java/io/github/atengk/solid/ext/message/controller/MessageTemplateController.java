package io.github.atengk.solid.ext.message.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.message.request.MessageStatusUpdateRequest;
import io.github.atengk.solid.ext.message.request.MessageTemplateCreateRequest;
import io.github.atengk.solid.ext.message.request.MessageTemplatePageQuery;
import io.github.atengk.solid.ext.message.request.MessageTemplatePreviewRequest;
import io.github.atengk.solid.ext.message.request.MessageTemplateUpdateRequest;
import io.github.atengk.solid.ext.message.service.MessageTemplateService;
import io.github.atengk.solid.ext.message.vo.MessageTemplateDetailVO;
import io.github.atengk.solid.ext.message.vo.MessageTemplateOptionVO;
import io.github.atengk.solid.ext.message.vo.MessageTemplatePageItemVO;
import io.github.atengk.solid.ext.message.vo.MessageTemplatePreviewVO;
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
 * 消息中心模板治理与权威防注入预览控制器（路由前缀：{@code /admin/ext/message/templates}）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@RestController
@RequestMapping("/admin/ext/message/templates")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.message", name = "enabled", havingValue = "true")
public class MessageTemplateController {

    private final MessageTemplateService messageTemplateService;

    /**
     * 分页查询当前租户下的消息模板列表。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    @SaCheckPermission("ext:message:list")
    @GetMapping("/page")
    public Result<PageResult<MessageTemplatePageItemVO>> page(@Valid MessageTemplatePageQuery query) {
        return Result.success(messageTemplateService.pageTemplates(query));
    }

    /**
     * 查询当前租户启用态消息模板下拉选项（附带变量声明 Schema）。
     *
     * @param channelType 可选通道类型筛选
     * @return 启用模板选项列表
     */
    @SaCheckPermission("ext:message:list")
    @GetMapping("/options")
    public Result<List<MessageTemplateOptionVO>> options(@RequestParam(required = false) String channelType) {
        return Result.success(messageTemplateService.listTemplateOptions(channelType));
    }

    /**
     * 查询指定消息模板详情。
     *
     * @param id 模板主键
     * @return 模板详情视图
     */
    @SaCheckPermission("ext:message:list")
    @GetMapping("/{id:\\d+}")
    public Result<MessageTemplateDetailVO> detail(@PathVariable Long id) {
        return Result.success(messageTemplateService.getTemplateDetail(id));
    }

    /**
     * 新增消息模板。
     *
     * @param request 新增模板请求
     * @return 创建后的模板详情视图
     */
    @SaCheckPermission("ext:message:template")
    @OperateLog(module = "消息中心", type = OperateTypeEnum.INSERT, description = "新增消息模板")
    @PostMapping
    public Result<MessageTemplateDetailVO> create(@Valid @RequestBody MessageTemplateCreateRequest request) {
        return Result.success(messageTemplateService.createTemplate(request));
    }

    /**
     * 编辑消息模板（编码与通道类型不可修改）。
     *
     * @param id      模板主键
     * @param request 编辑模板请求
     * @return 更新后的模板详情视图
     */
    @SaCheckPermission("ext:message:template")
    @OperateLog(module = "消息中心", type = OperateTypeEnum.UPDATE, description = "编辑消息模板")
    @PutMapping("/{id:\\d+}")
    public Result<MessageTemplateDetailVO> update(
            @PathVariable Long id,
            @Valid @RequestBody MessageTemplateUpdateRequest request
    ) {
        return Result.success(messageTemplateService.updateTemplate(id, request));
    }

    /**
     * 切换消息模板启用/停用状态。
     *
     * @param id      模板主键
     * @param request 状态更新请求
     * @return 更新后的模板详情视图
     */
    @SaCheckPermission("ext:message:template")
    @OperateLog(module = "消息中心", type = OperateTypeEnum.UPDATE, description = "切换消息模板状态")
    @PutMapping("/{id:\\d+}/status")
    public Result<MessageTemplateDetailVO> updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody MessageStatusUpdateRequest request
    ) {
        return Result.success(messageTemplateService.updateTemplateStatus(id, request));
    }

    /**
     * 逻辑删除指定消息模板（保留历史台账记录）。
     *
     * @param id 模板主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:message:template")
    @OperateLog(module = "消息中心", type = OperateTypeEnum.DELETE, description = "删除消息模板")
    @DeleteMapping("/{id:\\d+}")
    public Result<Void> delete(@PathVariable Long id) {
        messageTemplateService.deleteTemplate(id);
        return Result.success();
    }

    /**
     * 唯一后端权威模板实时防注入渲染预览接口。
     *
     * @param request 模板预览请求
     * @return 分通道安全渲染结果与未解析变量列表
     */
    @SaCheckPermission("ext:message:list")
    @PostMapping("/preview")
    public Result<MessageTemplatePreviewVO> preview(@Valid @RequestBody MessageTemplatePreviewRequest request) {
        return Result.success(messageTemplateService.previewTemplate(request));
    }
}
