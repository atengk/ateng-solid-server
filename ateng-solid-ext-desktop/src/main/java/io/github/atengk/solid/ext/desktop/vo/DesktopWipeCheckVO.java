package io.github.atengk.solid.ext.desktop.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 匿名防伪远程擦除状态核验响应视图（当终端不处于 {@code WIPE_PENDING} 时返回；命中 {@code WIPE_PENDING} 直接抛 {@code 129010}）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DesktopWipeCheckVO {

    /**
     * 终端记录主键
     */
    private Long deviceRecordId;

    /**
     * 当前终端信任状态（{@code ACTIVE} / {@code REVOKED} / {@code WIPED}）
     */
    private String trustStatus;

    /**
     * 是否需要执行远程擦除（本成功响应中恒为 {@code false}）
     */
    private Boolean wipeRequired;

    /**
     * 可选吊销或擦除原因说明
     */
    private String revokeReason;
}
