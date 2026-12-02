package io.github.atengk.solid.common;

import io.github.atengk.solid.common.constant.SolidConstants;

/**
 * 架构守卫规则 16 正向自检样本：共享核仅依赖公共原语常量，应当放行。
 *
 * @author Ateng
 * @since 2026-11-29
 */
public final class ArchGuardValidCommonSample {

    public int code() {
        return SolidConstants.TENANT_UNAVAILABLE_CODE;
    }
}
