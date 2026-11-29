package io.github.atengk.solid.common;

import io.github.atengk.solid.SolidApplication;

/**
 * 架构守卫规则 16 反向自检样本：共享核非法反向依赖单体启动宿主包，应当被拦截。
 *
 * @author Ateng
 * @since 2026-11-29
 */
public final class ArchGuardForbiddenCommonToBootstrapSample {

    @SuppressWarnings("unused")
    private Class<?> bootstrapClass() {
        return SolidApplication.class;
    }
}
