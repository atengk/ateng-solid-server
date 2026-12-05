package io.github.atengk.solid.ext.notice.request;

import com.fasterxml.jackson.annotation.JsonFormat;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 草稿发布或定时发布提交请求（{@code publishTime} 为空表示立即发布，非空表示提交定时发布）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Data
public class NoticePublishRequest {

    /**
     * 可选计划定时发布时间（为空立即发布；非空则必须晚于当前时间）
     */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime publishTime;
}
