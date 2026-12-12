package io.github.atengk.solid.common.spi.open;

/**
 * 开放平台 Scope 多值校验匹配模式。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public enum ScopeMatchMode {

    /**
     * 须同时拥有声明的全部 Scope（默认）。
     */
    ALL,

    /**
     * 拥有任意一个声明的 Scope 即放行。
     */
    ANY
}
