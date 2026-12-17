package io.github.atengk.solid.ext.document.controller;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import io.github.atengk.boot.core.model.Result;
import io.github.atengk.solid.ext.document.service.DocCapabilityService;
import io.github.atengk.solid.ext.document.vo.DocCapabilitiesVO;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 文档中心运行时能力与安全限额探测控制器（路由前缀：{@code /admin/ext/document/capabilities}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RestController
@RequestMapping("/admin/ext/document/capabilities")
@SaCheckLogin
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "ateng.solid.ext.document", name = "enabled", havingValue = "true")
public class DocCapabilityController {

    private final DocCapabilityService docCapabilityService;
    private final DocumentWebOperatorResolver operatorResolver;

    /**
     * 查询当前运行环境的 Gotenberg 转 PDF 可用性、异步批量开关与各类安全大小/页数限制。
     *
     * @return 文档中心运行时能力视图
     */
    @SaCheckPermission(
            value = {"ext:document:template:query", "ext:document:govern:execute"},
            mode = SaMode.OR
    )
    @GetMapping
    public Result<DocCapabilitiesVO> getCapabilities() {
        operatorResolver.resolveCurrentOperator();
        return Result.success(docCapabilityService.getCapabilities());
    }
}
