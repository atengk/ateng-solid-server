package io.github.atengk.solid.ext.workspace.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * {@code sync/push} 批量同步中单条记录的独立仲裁结果状态枚举。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Getter
@AllArgsConstructor
public enum WorkspaceSyncResultStatus {

    /**
     * 已成功落库或幂等收敛
     */
    APPLIED("APPLIED"),

    /**
     * 长文本便签检测到版本冲突或远端已删除墓碑，服务端拒绝覆写并回传远端最新快照
     */
    CONFLICT("CONFLICT"),

    /**
     * 轻量实体（待办/片段）检测到陈旧时间戳或命中远端删除墓碑，已忽略覆写并回传远端最新快照
     */
    STALE_IGNORED("STALE_IGNORED"),

    /**
     * 参数非法、内容超限、实体动作不支持或超过单用户配额而被单条拒收
     */
    REJECTED("REJECTED");

    private final String code;
}
