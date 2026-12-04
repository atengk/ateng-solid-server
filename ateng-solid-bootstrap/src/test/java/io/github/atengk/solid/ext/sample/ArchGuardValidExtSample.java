package io.github.atengk.solid.ext.sample;

import io.github.atengk.boot.satoken.annotation.Anonymous;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.system.api.dto.TenantAuthDTO;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 架构守卫规则 13、16 与 18 正向自检样本：扩展包仅依赖共享契约并声明匿名访问注解，应当放行。
 *
 * @author Ateng
 * @since 2026-12-03
 */
@Profile("archguard-never-active")
@RestController
public final class ArchGuardValidExtSample {

    @Anonymous
    @GetMapping("/ext/sample/ping")
    public String ping() {
        return SolidConstants.ADMIN_LOGIN_TYPE + ":" + TenantAuthDTO.class.getSimpleName();
    }
}
