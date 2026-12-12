package io.github.atengk.solid.common.spi.open;

import java.util.List;

/**
 * 供业务或扩展模块声明可控对外 API Scope 目录的跨模块 SPI，由管理台动态聚合供应用授权勾选。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public interface OpenPlatformScopeDescriptor {

    /**
     * 返回当前模块声明的开放平台 Scope 定义列表；无声明时必须返回空集合而非 {@code null}。
     *
     * @return Scope 定义只读列表
     */
    List<OpenPlatformScopeDefinition> getScopes();
}
