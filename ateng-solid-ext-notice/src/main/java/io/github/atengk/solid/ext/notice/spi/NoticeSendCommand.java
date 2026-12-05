package io.github.atengk.solid.ext.notice.spi;

import io.github.atengk.solid.ext.notice.enums.NoticeLevelEnum;
import io.github.atengk.solid.ext.notice.enums.NoticeTypeEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 内部业务域发信命令参数（默认体裁为站内信 {@link NoticeTypeEnum#MESSAGE}）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NoticeSendCommand {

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
     * 通知体裁（默认 MESSAGE 站内信）
     */
    @Builder.Default
    private String noticeType = NoticeTypeEnum.MESSAGE.getCode();

    /**
     * 重要程度（默认 NORMAL）
     */
    @Builder.Default
    private String level = NoticeLevelEnum.NORMAL.getCode();

    /**
     * 投递范围（ALL / DEPT / ROLE / USER，必填）
     */
    private String targetType;

    /**
     * 定向目标主键列表（ALL 时可空）
     */
    private List<Long> targetIds;

    /**
     * 可选站内相对路由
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
