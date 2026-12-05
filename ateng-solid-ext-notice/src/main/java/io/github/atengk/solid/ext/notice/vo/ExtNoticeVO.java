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
 * 管理端通知公告与站内信视图对象（用于分页与详情返回，包含目标回显及已读统计）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExtNoticeVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 通知主键
     */
    private Long id;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 通知标题
     */
    private String title;

    /**
     * 通知纯文本正文
     */
    private String content;

    /**
     * 通知体裁（ANNOUNCEMENT / MESSAGE）
     */
    private String noticeType;

    /**
     * 重要程度（NORMAL / IMPORTANT / URGENT）
     */
    private String level;

    /**
     * 生命周期状态（DRAFT / SCHEDULED / PUBLISHED / REVOKED）
     */
    private String status;

    /**
     * 投递范围（ALL / DEPT / ROLE / USER）
     */
    private String targetType;

    /**
     * 定向目标主键列表（ALL 为空集合）
     */
    @Builder.Default
    private List<Long> targetIds = Collections.emptyList();

    /**
     * 定向目标名称回显列表（详情接口填充部门名称、角色名称或用户展示名）
     */
    @Builder.Default
    private List<String> targetNames = Collections.emptyList();

    /**
     * 可选站内跳转相对路径
     */
    private String bizUrl;

    /**
     * 计划或实际发布时间
     */
    private LocalDateTime publishTime;

    /**
     * 撤回时间（不可逆终态）
     */
    private LocalDateTime revokeTime;

    /**
     * 发布瞬间目标人数基数快照
     */
    private Integer snapshotRecipientCount;

    /**
     * 定时发布触发超限或失败退回草稿原因
     */
    private String failReason;

    /**
     * 发布人用户主键快照
     */
    private Long publishUserId;

    /**
     * 发布人名称快照
     */
    private String publishUserName;

    /**
     * 真实已读人数（统计 {@code ext_notice_receipt} 中 {@code is_read = 1} 条数）
     */
    private Long readCount;

    /**
     * 未读人数（定向投递根据快照与已读动态推算；全员广播为 {@code null}）
     */
    private Long unreadCount;

    /**
     * 创建人
     */
    private String createBy;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
