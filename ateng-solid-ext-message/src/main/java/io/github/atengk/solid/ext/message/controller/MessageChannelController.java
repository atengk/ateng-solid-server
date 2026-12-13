package io.github.atengk.solid.ext.message.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.boot.web.annotation.OperateLog;
import io.github.atengk.solid.ext.message.request.MessageChannelCreateRequest;
import io.github.atengk.solid.ext.message.request.MessageChannelPageQuery;
import io.github.atengk.solid.ext.message.request.MessageChannelTestRequest;
import io.github.atengk.solid.ext.message.request.MessageChannelUpdateRequest;
import io.github.atengk.solid.ext.message.request.MessageStatusUpdateRequest;
import io.github.atengk.solid.ext.message.service.MessageChannelService;
import io.github.atengk.solid.ext.message.vo.MessageChannelDetailVO;
import io.github.atengk.solid.ext.message.vo.MessageChannelOptionVO;
import io.github.atengk.solid.ext.message.vo.MessageChannelPageItemVO;
import io.github.atengk.solid.ext.message.vo.MessageChannelTestResultVO;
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
 * 消息中心多通道触达渠道管理控制器（路由前缀：{@code /admin/ext/message/channels}）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@RestController
@RequestMapping("/admin/ext/message/channels")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.message", name = "enabled", havingValue = "true")
public class MessageChannelController {

    private final MessageChannelService messageChannelService;

    /**
     * 分页查询当前租户下的消息渠道列表（仅返脱敏凭据状态摘要）。
     *
     * @param query 分页与筛选参数
     * @return 标准分页视图
     */
    @SaCheckPermission("ext:message:list")
    @GetMapping("/page")
    public Result<PageResult<MessageChannelPageItemVO>> page(@Valid MessageChannelPageQuery query) {
        return Result.success(messageChannelService.pageChannels(query));
    }

    /**
     * 获取当前租户启用态消息渠道下拉选项。
     *
     * @param channelType 可选通道类型筛选
     * @return 启用渠道精简列表
     */
    @SaCheckPermission("ext:message:list")
    @GetMapping("/options")
    public Result<List<MessageChannelOptionVO>> options(@RequestParam(required = false) String channelType) {
        return Result.success(messageChannelService.listChannelOptions(channelType));
    }

    /**
     * 查询单个消息渠道详情（含完整公开配置与只读凭据脱敏摘要）。
     *
     * @param id 渠道主键
     * @return 渠道详情视图
     */
    @SaCheckPermission("ext:message:list")
    @GetMapping("/{id:\\d+}")
    public Result<MessageChannelDetailVO> detail(@PathVariable Long id) {
        return Result.success(messageChannelService.getChannelDetail(id));
    }

    /**
     * 新增消息渠道。
     *
     * @param request 新增请求参数
     * @return 创建后的渠道详情视图
     */
    @SaCheckPermission("ext:message:channel")
    @OperateLog(module = "消息中心", type = OperateTypeEnum.INSERT, description = "新增消息渠道")
    @PostMapping
    public Result<MessageChannelDetailVO> create(@Valid @RequestBody MessageChannelCreateRequest request) {
        return Result.success(messageChannelService.createChannel(request));
    }

    /**
     * 编辑消息渠道（编码与类型不可变，凭据留空不变）。
     *
     * @param id      渠道主键
     * @param request 编辑请求参数
     * @return 更新后的渠道详情视图
     */
    @SaCheckPermission("ext:message:channel")
    @OperateLog(module = "消息中心", type = OperateTypeEnum.UPDATE, description = "编辑消息渠道")
    @PutMapping("/{id:\\d+}")
    public Result<MessageChannelDetailVO> update(
            @PathVariable Long id,
            @Valid @RequestBody MessageChannelUpdateRequest request
    ) {
        return Result.success(messageChannelService.updateChannel(id, request));
    }

    /**
     * 切换消息渠道启用/停用状态并广播集群缓存驱逐。
     *
     * @param id      渠道主键
     * @param request 状态更新请求
     * @return 更新后的渠道详情视图
     */
    @SaCheckPermission("ext:message:channel")
    @OperateLog(module = "消息中心", type = OperateTypeEnum.UPDATE, description = "切换消息渠道状态")
    @PutMapping("/{id:\\d+}/status")
    public Result<MessageChannelDetailVO> updateStatus(
            @PathVariable Long id,
            @Valid @RequestBody MessageStatusUpdateRequest request
    ) {
        return Result.success(messageChannelService.updateChannelStatus(id, request));
    }

    /**
     * 删除指定消息渠道（若已被有效模板绑定则阻断删除）。
     *
     * @param id 渠道主键
     * @return 空成功响应
     */
    @SaCheckPermission("ext:message:channel")
    @OperateLog(module = "消息中心", type = OperateTypeEnum.DELETE, description = "删除消息渠道")
    @DeleteMapping("/{id:\\d+}")
    public Result<Void> delete(@PathVariable Long id) {
        messageChannelService.deleteChannel(id);
        return Result.success();
    }

    /**
     * 执行消息渠道连通性探测或直发测试并落库 {@code is_test=1} 审计记录。
     *
     * @param request 通道测试请求
     * @return 连通性测试结果视图
     */
    @SaCheckPermission("ext:message:channel")
    @OperateLog(module = "消息中心", type = OperateTypeEnum.OTHER, description = "测试消息渠道连通性")
    @PostMapping("/test")
    public Result<MessageChannelTestResultVO> test(@Valid @RequestBody MessageChannelTestRequest request) {
        return Result.success(messageChannelService.testChannel(request));
    }
}
