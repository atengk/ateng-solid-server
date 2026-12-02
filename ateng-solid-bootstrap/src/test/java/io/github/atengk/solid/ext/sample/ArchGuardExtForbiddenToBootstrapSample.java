package io.github.atengk.solid.ext.sample;

import io.github.atengk.solid.SolidApplication;

/**
 * 架构守卫规则 16 反向自检样本：扩展包非法反向依赖单体启动宿主包，应当被拦截。
 *
 * @author Ateng
 * @since 2026-12-03
 */
public final class ArchGuardExtForbiddenToBootstrapSample {

    @SuppressWarnings("unused")
    private Class<?> bootstrapClass() {
        return SolidApplication.class;
    }
}
