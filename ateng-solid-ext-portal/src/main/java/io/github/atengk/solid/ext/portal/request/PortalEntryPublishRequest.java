package io.github.atengk.solid.ext.portal.request;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 门户内容条目立即发布或定时发布请求参数。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
public class PortalEntryPublishRequest {

    /**
     * 可选定时发布时间（为空表示立即发布为 {@code PUBLISHED}；非空表示定时发布为 {@code SCHEDULED}，必须晚于当前时间）
     */
    private LocalDateTime publishTime;
}
