package io.github.atengk.solid.ext.desktop.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 桌面端三态更新策略视图对象（供冷启动登录前 {@code /policy} 与运行期心跳共用）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DesktopUpdatePolicyVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 策略类型：已是最新无需更新
     */
    public static final String UPDATE_TYPE_UP_TO_DATE = "UP_TO_DATE";

    /**
     * 策略类型：存在可选更新
     */
    public static final String UPDATE_TYPE_OPTIONAL = "OPTIONAL";

    /**
     * 策略类型：低于最低兼容版本须强制更新
     */
    public static final String UPDATE_TYPE_FORCE = "FORCE";

    /**
     * 更新裁决类型（UP_TO_DATE / OPTIONAL / FORCE）
     */
    private String updateType;

    /**
     * 是否要求强制更新（{@code UPDATE_TYPE_FORCE.equals(updateType)}）
     */
    private boolean forceUpdate;

    /**
     * 当前通道与平台架构下的最新已发布版本号（无已发布版本时为空）
     */
    private String latestVersion;

    /**
     * 最新已发布版本声明的最低兼容版本号（未设置时为空）
     */
    private String minSupportedVersion;

    /**
     * 最新版本更新说明
     */
    private String releaseNotes;

    /**
     * 最新版本安装包下载地址
     */
    private String downloadUrl;

    /**
     * 最新版本发布时间
     */
    private LocalDateTime publishTime;
}
