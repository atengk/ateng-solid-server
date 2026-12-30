package io.github.atengk.solid.ext.notice.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

/**
 * 用户跨端通知免打扰偏好响应视图。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NoticeUserPrefVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 是否启用免打扰总开关
     */
    private Boolean dndEnabled;

    /**
     * 免打扰开始时间（{@code HH:mm}，可空）
     */
    private String dndStartTime;

    /**
     * 免打扰结束时间（{@code HH:mm}，可空）
     */
    private String dndEndTime;

    /**
     * 静音的通知体裁编码列表（无配置时返回空列表）
     */
    @Builder.Default
    private List<String> mutedTypes = Collections.emptyList();

    /**
     * 是否允许紧急级别（{@code URGENT}）穿透免打扰（默认 {@code true}）
     */
    private Boolean allowUrgentBreakthrough;

    /**
     * 最近更新时间（尚未持久化过个性化配置时为空）
     */
    private LocalDateTime updateTime;
}
