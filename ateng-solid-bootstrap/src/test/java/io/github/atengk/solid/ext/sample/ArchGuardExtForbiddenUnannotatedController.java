package io.github.atengk.solid.ext.sample;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 架构守卫规则 13 反向自检样本：扩展控制器方法缺失鉴权或匿名注解，应当被拦截。
 *
 * @author Ateng
 * @since 2026-12-03
 */
@Profile("archguard-never-active")
@RestController
public final class ArchGuardExtForbiddenUnannotatedController {

    @GetMapping("/ext/sample/open")
    public String open() {
        return "open";
    }
}
