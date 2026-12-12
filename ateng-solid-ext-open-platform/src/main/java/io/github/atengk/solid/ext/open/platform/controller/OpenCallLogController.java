package io.github.atengk.solid.ext.open.platform.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.solid.ext.open.platform.request.OpenCallLogPageQuery;
import io.github.atengk.solid.ext.open.platform.service.OpenCallLogService;
import io.github.atengk.solid.ext.open.platform.vo.OpenCallLogVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 开放平台入站 API 调用审计日志查询控制器（路由前缀：{@code /admin/ext/open-platform/call-logs}）。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@RestController
@RequestMapping("/admin/ext/open-platform/call-logs")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.open-platform", name = "enabled", havingValue = "true")
public class OpenCallLogController {

    private final OpenCallLogService openCallLogService;

    /**
     * 分页查询当前租户下的入站开放 API 调用审计日志。
     *
     * @param query 分页与筛选参数
     * @return 调用日志分页结果
     */
    @SaCheckPermission("ext:open-platform:log")
    @GetMapping("/page")
    public Result<PageResult<OpenCallLogVO>> page(@Valid OpenCallLogPageQuery query) {
        return Result.success(openCallLogService.pageCallLogs(query));
    }

    /**
     * 查询单条入站开放 API 调用审计日志详情。
     *
     * @param id 调用日志主键
     * @return 调用日志详情视图
     */
    @SaCheckPermission("ext:open-platform:log")
    @GetMapping("/{id}")
    public Result<OpenCallLogVO> detail(@PathVariable Long id) {
        return Result.success(openCallLogService.getCallLogDetail(id));
    }
}
