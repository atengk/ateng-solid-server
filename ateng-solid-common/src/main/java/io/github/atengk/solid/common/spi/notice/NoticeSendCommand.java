package io.github.atengk.solid.common.spi.notice;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 内部业务域站内通知投递命令（纯 Java 载荷，零 {@code ext-notice} 枚举强依赖）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NoticeSendCommand implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 目标租户主键（为空时回退当前上下文生效租户）
     */
    private Long tenantId;

    /**
     * 通知标题（必填）
     */
    private String title;

    /**
     * 通知纯文本正文（必填）
     */
    private String content;

    /**
     * 通知体裁编码（默认 {@code MESSAGE}，可选 {@code ANNOUNCEMENT}）
     */
    @Builder.Default
    private String noticeType = "MESSAGE";

    /**
     * 重要程度编码（默认 {@code NORMAL}，可选 {@code IMPORTANT} / {@code URGENT}）
     */
    @Builder.Default
    private String level = "NORMAL";

    /**
     * 投递范围（{@code ALL} / {@code DEPT} / {@code ROLE} / {@code USER}，必填）
     */
    private String targetType;

    /**
     * 定向目标主键列表（投递范围为 {@code ALL} 时可空）
     */
    private List<Long> targetIds;

    /**
     * 可选站内相对路由（如 {@code /ext/workflow/workbench}）
     */
    private String bizUrl;

    /**
     * 可选定时发布时间（为空立即发布，非空则提交定时）
     */
    private LocalDateTime publishTime;

    /**
     * 可选发布人用户主键快照
     */
    private Long publishUserId;

    /**
     * 可选发布人名称快照
     */
    private String publishUserName;
}
