package io.github.atengk.solid.ext.workspace.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.workspace.service.WorkspaceGlobalSearchService;
import io.github.atengk.solid.ext.workspace.vo.WorkspaceGlobalSearchVO;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 桌面命令面板多源并发全局聚合检索控制器（{@code GET /admin/ext/workspace/search}）：
 * 仅需管理端员工登录态（{@code @SaCheckLogin}），强锁定真实归属租户 {@code ownerTenantId} 并按实时权限隔离 6 源检索结果。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/admin/ext/workspace/search")
@SaCheckLogin(type = SolidConstants.ADMIN_LOGIN_TYPE)
@ConditionalOnProperty(prefix = "ateng.solid.ext.workspace", name = "enabled", havingValue = "true")
public class WorkspaceGlobalSearchController {

    private final WorkspaceGlobalSearchService workspaceGlobalSearchService;

    /**
     * 基于 Java 21 虚拟线程并发聚合全部就绪 {@code SolidGlobalSearchProvider}，单源超时或异常自动降级至 {@code degradedCategories}。
     *
     * @param keyword    检索关键词（去空白后 1~100 字符，缺失或超长抛 {@code 130008}）
     * @param categories 可选分类过滤（支持逗号分隔或重复参数，如 {@code COLLEAGUE,WORKFLOW}）
     * @param limit      可选单类结果上限（夹逼 {@code 1..10}，默认 {@code 5}）
     * @return 按分类排序的全局聚合检索视图
     */
    @GetMapping
    public Result<WorkspaceGlobalSearchVO> search(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) List<String> categories,
            @RequestParam(required = false) Integer limit
    ) {
        return Result.success(workspaceGlobalSearchService.search(keyword, categories, limit));
    }
}
