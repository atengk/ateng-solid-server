package io.github.atengk.solid.ext.notice.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseLogicEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 通知公告与站内信主表持久层实体，映射 {@code ext_notice} 并受工作租户隔离与逻辑删除约束。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_notice")
public class ExtNotice extends BaseLogicEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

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
     * 投递范围类型（ALL / DEPT / ROLE / USER）
     */
    private String targetType;

    /**
     * 有序序列化目标主键集合（JSON 数组字符串，ALL 时为空）
     */
    private String targetIds;

    /**
     * 可选站内跳转相对路由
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
     * 发布瞬间解析出的有效接收人基数快照（ALL 时默认为 0）
     */
    private Integer snapshotRecipientCount;

    /**
     * 定时发布触发异常或超限退回草稿原因
     */
    private String failReason;

    /**
     * 发布人用户主键快照
     */
    private Long publishUserId;

    /**
     * 发布人账号/名称冗余快照
     */
    private String publishUserName;
}
