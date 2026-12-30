package io.github.atengk.solid.ext.notice.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 终端用户个人收件箱、顶栏最近列表及单条详情视图对象（已读状态与全员零扇出动态聚合后返回）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NoticeInboxVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 通知主键
     */
    private Long id;

    /**
     * 通知体裁（ANNOUNCEMENT / MESSAGE）
     */
    private String noticeType;

    /**
     * 重要程度（NORMAL / IMPORTANT / URGENT）
     */
    private String level;

    /**
     * 通知标题
     */
    private String title;

    /**
     * 通知纯文本正文（列表与最近抽屉不承载正文，仅单条详情返回）
     */
    private String content;

    /**
     * 投递范围（ALL / DEPT / ROLE / USER）
     */
    private String targetType;

    /**
     * 可选站内跳转相对路径
     */
    private String bizUrl;

    /**
     * 实际发布时间
     */
    private LocalDateTime publishTime;

    /**
     * 当前登录人是否已读（0未读 1已读）
     */
    private Integer isRead;

    /**
     * 当前登录人首次已读时间
     */
    private LocalDateTime readTime;

    /**
     * 当前登录人是否已隐藏（0显示 1隐藏，供增量同步校准隐藏态）
     */
    private Integer isHidden;
}
