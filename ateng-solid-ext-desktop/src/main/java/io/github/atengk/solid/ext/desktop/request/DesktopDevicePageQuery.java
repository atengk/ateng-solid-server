package io.github.atengk.solid.ext.desktop.request;

import io.github.atengk.boot.core.model.PageQuery;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 管理端租户桌面终端信任台账分页查询参数（{@code GET /admin/ext/desktop/devices/page}）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class DesktopDevicePageQuery extends PageQuery {

    /**
     * 按信任状态筛选（{@code ACTIVE} / {@code REVOKED} / {@code WIPE_PENDING} / {@code WIPED}）
     */
    private String trustStatus;

    /**
     * 按操作系统类型筛选（{@code WINDOWS} / {@code MACOS} / {@code LINUX}）
     */
    private String osType;

    /**
     * 关键词模糊检索（匹配员工账号、设备名称或设备指纹 {@code deviceId}）
     */
    private String keyword;
}
