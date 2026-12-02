package io.github.atengk.solid.security;

import io.github.atengk.solid.auth.result.AuthResultCode;
import io.github.atengk.solid.system.entity.SysUser;
import org.springframework.data.redis.core.StringRedisTemplate;

import javax.sql.DataSource;

/**
 * 架构守卫规则 17 反向自检样本集：分别校验安全护栏模块禁止依赖 {@code system} 实现、{@code auth}、持久层与 Redis。
 *
 * @author Ateng
 * @since 2026-11-29
 */
public final class ArchGuardSecurityViolationSamples {

    private ArchGuardSecurityViolationSamples() {
    }

    /**
     * 非法依赖系统实现包样本
     */
    public static final class ToSystemImpl {
        @SuppressWarnings("unused")
        private SysUser sysUser;
    }

    /**
     * 非法依赖认证实现包样本
     */
    public static final class ToAuth {
        @SuppressWarnings("unused")
        private AuthResultCode authResultCode;
    }

    /**
     * 非法依赖持久层 JDBC 样本
     */
    public static final class ToJdbc {
        @SuppressWarnings("unused")
        private DataSource dataSource;
    }

    /**
     * 非法依赖 Redis 样本
     */
    public static final class ToRedis {
        @SuppressWarnings("unused")
        private StringRedisTemplate redisTemplate;
    }
}
