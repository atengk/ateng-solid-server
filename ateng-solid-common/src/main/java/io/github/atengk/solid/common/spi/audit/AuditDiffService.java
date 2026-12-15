package io.github.atengk.solid.common.spi.audit;

import io.github.atengk.boot.core.audit.OperateTypeEnum;

import java.util.Map;

/**
 * 字段级数据变更 Diff 审计公共 SPI（扩展停用或物理裁剪时自动由 {@link NoopAuditDiffService} 零开销退避）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public interface AuditDiffService {

    /**
     * 返回字段变更审计能力是否已激活；核心域调用方在组装改前改后快照与关联译文前应先检查此卫语句。
     *
     * @return 启用返回 {@code true}，默认返回 {@code false}
     */
    default boolean isEnabled() {
        return false;
    }

    /**
     * 显式提交结构化字段与集合变更对比指令，由扩展实现完成同期计算、脱敏冻结与异步持久化。
     *
     * @param command 结构化变更指令（停用或空实现下允许安全忽略）
     */
    void record(AuditDiffCommand command);

    /**
     * 面向二开或轻量 POJO 对象的通用对象对比与记录快捷入口。
     *
     * @param bizType     业务类型编码
     * @param bizName     业务展示名称
     * @param bizId       业务主键字符串
     * @param bizLabel    目标对象操作瞬间可读名称
     * @param operateType 操作类型枚举
     * @param before      变更前对象（创建场景为 {@code null}）
     * @param after       变更后对象（删除场景为 {@code null}）
     * @param extra       可选扩展上下文（可传入 {@code tenantIdOverride} 等覆盖字段）
     */
    default void recordObjectDiff(String bizType, String bizName, String bizId, String bizLabel,
                                  OperateTypeEnum operateType, Object before, Object after,
                                  Map<String, Object> extra) {
    }
}
