package io.github.atengk.solid.cloud.system.facade;

import io.github.atengk.solid.system.mapper.SysUserMapper;
import org.springframework.transaction.annotation.Transactional;

/**
 * 架构守卫自检反样本集（不贴附 {@code @DubboService} 或 Spring 注解，绝不干扰容器装配）。
 *
 * @author Ateng
 * @since 2026-11-29
 */
public final class CloudSystemFacadeSampleViolations {

    private CloudSystemFacadeSampleViolations() {
    }

    @Transactional
    public static final class TransactionalFacade {
    }

    public static final class MapperUsingFacade {
        @SuppressWarnings("unused")
        private SysUserMapper sysUserMapper;
    }
}
