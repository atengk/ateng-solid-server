package io.github.atengk.solid.ext.desktop.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 匿名防伪远程擦除完成审计回执响应视图（{@code POST /public/ext/desktop/devices/wipe-ack}）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DesktopWipeAckVO {

    /**
     * 终端记录主键
     */
    private Long deviceRecordId;

    /**
     * 确认后的终端状态（恒为 {@code WIPED}）
     */
    private String trustStatus;

    /**
     * 服务端记录的本地离线隔离库销毁完成回执时间
     */
    private LocalDateTime wipedAt;
}
