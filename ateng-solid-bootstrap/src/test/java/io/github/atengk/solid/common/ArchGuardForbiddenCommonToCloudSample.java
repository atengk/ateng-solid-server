package io.github.atengk.solid.common;

import io.github.atengk.solid.cloud.ArchGuardCloudShellStub;

/**
 * 架构守卫规则 16 反向自检样本：共享核非法依赖微服务启动壳包，应当被拦截。
 *
 * @author Ateng
 * @since 2026-11-29
 */
public final class ArchGuardForbiddenCommonToCloudSample {

    @SuppressWarnings("unused")
    private ArchGuardCloudShellStub cloudShellStub;
}
