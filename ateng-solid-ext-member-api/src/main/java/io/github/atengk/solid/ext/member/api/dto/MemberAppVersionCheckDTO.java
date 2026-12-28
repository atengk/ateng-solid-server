package io.github.atengk.solid.ext.member.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * C 端原生 App 三态版本检查结果传输对象（零密钥公开视图）。
 *
 * @author Ateng
 * @since 2026-12-28
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MemberAppVersionCheckDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 更新策略：已是最新版本
     */
    public static final String UPDATE_TYPE_UP_TO_DATE = "UP_TO_DATE";

    /**
     * 更新策略：可选升级
     */
    public static final String UPDATE_TYPE_OPTIONAL = "OPTIONAL";

    /**
     * 更新策略：强制升级
     */
    public static final String UPDATE_TYPE_FORCE = "FORCE";

    /**
     * 更新策略枚举值（{@code UP_TO_DATE} / {@code OPTIONAL} / {@code FORCE}）
     */
    private String updateType;

    /**
     * 最新已发布展示版本号（无已发布记录时为空）
     */
    private String latestVersionName;

    /**
     * 最新已发布构建号（无已发布记录时为空）
     */
    private Integer latestVersionCode;

    /**
     * 最低兼容构建号（无已发布记录时为空）
     */
    private Integer minSupportedCode;

    /**
     * 更新日志说明（无已发布记录时为空）
     */
    private String updateLog;

    /**
     * 合规下载或应用商店外链（无已发布记录时为空）
     */
    private String downloadUrl;

    /**
     * 最近发布时间（无已发布记录时为空）
     */
    private LocalDateTime publishTime;
}
