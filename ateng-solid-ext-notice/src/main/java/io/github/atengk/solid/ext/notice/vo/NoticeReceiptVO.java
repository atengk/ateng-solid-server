package io.github.atengk.solid.ext.notice.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 管理端通知阅读回执明细视图对象（定向通知包含全部接收人状态；全员公告仅包含已读人员）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NoticeReceiptVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 回执主键
     */
    private Long id;

    /**
     * 通知主键
     */
    private Long noticeId;

    /**
     * 接收人用户主键
     */
    private Long userId;

    /**
     * 接收人登录账号
     */
    private String username;

    /**
     * 接收人昵称
     */
    private String nickname;

    /**
     * 接收人所属部门名称
     */
    private String deptName;

    /**
     * 是否已读（0未读 1已读）
     */
    private Integer isRead;

    /**
     * 首次已读时间
     */
    private LocalDateTime readTime;

    /**
     * 个人收件箱是否已隐藏（0未隐藏 1已隐藏）
     */
    private Integer isHidden;

    /**
     * 个人隐藏时间
     */
    private LocalDateTime hiddenTime;

    /**
     * 回执记录创建时间
     */
    private LocalDateTime createTime;
}
