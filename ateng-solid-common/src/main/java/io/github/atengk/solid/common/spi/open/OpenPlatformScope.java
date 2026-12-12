package io.github.atengk.solid.common.spi.open;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 声明对外开放 API（{@code /open/**}）所需的最小授权 Scope，未标注此注解的开放接口默认 Fail-Closed 拒止。
 *
 * @author Ateng
 * @since 2026-12-12
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface OpenPlatformScope {

    /**
     * 所需 Scope 编码数组（如 {@code "open:ping:read"}）。
     *
     * @return Scope 编码集合
     */
    String[] value();

    /**
     * 多 Scope 匹配模式，默认 {@link ScopeMatchMode#ALL}。
     *
     * @return Scope 匹配模式
     */
    ScopeMatchMode mode() default ScopeMatchMode.ALL;
}
