package io.github.atengk.solid.ext.notice.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDateTime;

/**
 * 通知公告管理端分页检索请求。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class NoticePageQueryRequest extends PageQuery {

    /**
     * 通知标题关键字（模糊匹配）
     */
    @Size(max = 200, message = "标题关键字长度不能超过 200 个字符")
    private String title;

    /**
     * 通知体裁（ANNOUNCEMENT / MESSAGE）
     */
    @Size(max = 32, message = "通知体裁长度不能超过 32 个字符")
    private String noticeType;

    /**
     * 重要程度（NORMAL / IMPORTANT / URGENT）
     */
    @Size(max = 32, message = "重要程度长度不能超过 32 个字符")
    private String level;

    /**
     * 生命周期状态（DRAFT / SCHEDULED / PUBLISHED / REVOKED）
     */
    @Size(max = 32, message = "通知状态长度不能超过 32 个字符")
    private String status;

    /**
     * 投递范围（ALL / DEPT / ROLE / USER）
     */
    @Size(max = 32, message = "投递范围长度不能超过 32 个字符")
    private String targetType;

    /**
     * 创建起始时间（含）
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime beginTime;

    /**
     * 创建截止时间（含）
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime endTime;
}
