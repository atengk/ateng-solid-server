package io.github.atengk.solid.ext.notice.request;

import lombok.Data;

import java.util.List;

/**
 * 用户跨端通知免打扰偏好保存请求体。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
public class NoticeUserPrefUpdateRequest {

    /**
     * 是否启用免打扰总开关（为空默认 {@code false}）
     */
    private Boolean dndEnabled;

    /**
     * 免打扰开始时间（{@code HH:mm}，须与结束时间成对提供或同时为空）
     */
    private String dndStartTime;

    /**
     * 免打扰结束时间（{@code HH:mm}，允许跨午夜如 {@code 22:00 ~ 08:00}，不可与开始时间相同）
     */
    private String dndEndTime;

    /**
     * 静音的通知体裁编码列表（仅允许 {@code ANNOUNCEMENT} / {@code MESSAGE}，可为空）
     */
    private List<String> mutedTypes;

    /**
     * 是否允许紧急级别（{@code URGENT}）通知穿透免打扰提醒（为空默认 {@code true}）
     */
    private Boolean allowUrgentBreakthrough;
}
