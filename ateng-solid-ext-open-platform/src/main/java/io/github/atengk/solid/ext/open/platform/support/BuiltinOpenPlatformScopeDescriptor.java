package io.github.atengk.solid.ext.open.platform.support;

import io.github.atengk.solid.common.spi.open.OpenPlatformScopeDefinition;
import io.github.atengk.solid.common.spi.open.OpenPlatformScopeDescriptor;

import java.util.List;

/**
 * 开放平台内置默认 API Scope 目录声明器，注册入站连通性探针 {@code open:ping:read}。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public class BuiltinOpenPlatformScopeDescriptor implements OpenPlatformScopeDescriptor {

    /**
     * 内置连通性探针 Scope 编码
     */
    public static final String SCOPE_PING_READ = "open:ping:read";

    @Override
    public List<OpenPlatformScopeDefinition> getScopes() {
        return List.of(
                new OpenPlatformScopeDefinition(
                        SCOPE_PING_READ,
                        "基础连通性",
                        "连通性探针读取",
                        "允许调用 GET /open/v1/ping 验证 HMAC-SHA256 签名、工作租户绑定与动态限流配置"
                )
        );
    }
}
