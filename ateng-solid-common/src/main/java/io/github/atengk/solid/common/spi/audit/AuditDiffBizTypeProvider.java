package io.github.atengk.solid.common.spi.audit;

import java.util.Map;

/**
 * 二开扩展业务类型元数据发现 SPI，用于向审计查询端注册自定义 {@code bizType -> bizName} 映射。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@FunctionalInterface
public interface AuditDiffBizTypeProvider {

    /**
     * 返回当前扩展或业务模块注册的审计业务类型编码与中文展示名称映射（不得返回 {@code null}）。
     *
     * @return {@code bizType -> bizName} 不可变或有序映射
     */
    Map<String, String> getBizTypes();
}
