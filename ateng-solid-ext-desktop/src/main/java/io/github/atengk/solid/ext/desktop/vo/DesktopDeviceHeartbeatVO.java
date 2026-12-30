package io.github.atengk.solid.ext.desktop.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.time.LocalDateTime;

/**
 * 桌面客户端认证心跳响应视图：仅首次登记或管理员恢复信任后一次性返回明文 {@code deviceSecret}，
 * 常规活跃心跳下 {@code deviceSecret} 恒为 {@code null}，并附带轻量三态更新策略摘要。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@ToString(exclude = "deviceSecret")
public class DesktopDeviceHeartbeatVO {

    /**
     * 服务端签发的桌面终端台账主键（客户端存入 OS Keychain 供匿名擦除消歧）
     */
    private Long deviceRecordId;

    /**
     * 一次性下发的 32 字节 Base64URL 防伪对称密钥（常规活跃心跳恒为 {@code null}）
     */
    private String deviceSecret;

    /**
     * 终端当前信任状态（正常回包恒为 {@code ACTIVE}）
     */
    private String trustStatus;

    /**
     * 服务端当前时间
     */
    private LocalDateTime serverTime;

    /**
     * 轻量更新策略状态（{@code UP_TO_DATE} / {@code OPTIONAL} / {@code FORCE}）
     */
    private String updateType;

    /**
     * 是否触发最低版本强制更新门禁
     */
    private Boolean forceUpdate;

    /**
     * 匹配通道/平台/架构的最新已发布版本号
     */
    private String latestVersion;

    /**
     * 最新已发布记录配置的最低兼容版本号
     */
    private String minSupportedVersion;
}
