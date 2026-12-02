package io.github.atengk.solid.ext.sample;

import io.github.atengk.solid.cloud.ArchGuardCloudShellStub;

/**
 * 架构守卫规则 16 反向自检样本：扩展包非法依赖微服务启动壳包，应当被拦截。
 *
 * @author Ateng
 * @since 2026-12-03
 */
public final class ArchGuardExtForbiddenToCloudSample {

    @SuppressWarnings("unused")
    private ArchGuardCloudShellStub cloudShellStub;
}
