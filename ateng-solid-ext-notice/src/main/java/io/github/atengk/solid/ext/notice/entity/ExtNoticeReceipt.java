package io.github.atengk.solid.ext.notice.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseIdEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 通知阅读与个人收件箱隐藏回执持久层实体，映射 {@code ext_notice_receipt}（无软删列）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_notice_receipt")
public class ExtNoticeReceipt extends BaseIdEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 通知主键
     */
    private Long noticeId;

    /**
     * 接收人用户主键
     */
    private Long userId;

    /**
     * 是否已读（0未读 1已读）
     */
    private Integer isRead;

    /**
     * 首次已读时间
     */
    private LocalDateTime readTime;

    /**
     * 个人收件箱是否隐藏（0显示 1隐藏，不伪造已读）
     */
    private Integer isHidden;

    /**
     * 个人隐藏操作时间
     */
    private LocalDateTime hiddenTime;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
