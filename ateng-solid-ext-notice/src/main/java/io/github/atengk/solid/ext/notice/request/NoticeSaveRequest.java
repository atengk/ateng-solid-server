package io.github.atengk.solid.ext.notice.request;

import com.fasterxml.jackson.annotation.JsonFormat;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 通知公告与站内信新增或编辑提交请求（支持保存草稿、立即发布或提交定时发布）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Data
public class NoticeSaveRequest {

    /**
     * 通知标题
     */
    @NotBlank(message = "通知标题不能为空")
    @Size(max = 200, message = "通知标题长度不能超过 200 个字符")
    private String title;

    /**
     * 通知纯文本正文
     */
    @NotBlank(message = "通知正文不能为空")
    @Size(max = 20000, message = "通知正文长度不能超过 20000 个字符")
    private String content;

    /**
     * 通知体裁（ANNOUNCEMENT / MESSAGE）
     */
    @NotBlank(message = "通知体裁不能为空")
    @Size(max = 32, message = "通知体裁长度不能超过 32 个字符")
    private String noticeType;

    /**
     * 重要程度（NORMAL / IMPORTANT / URGENT）
     */
    @NotBlank(message = "重要程度不能为空")
    @Size(max = 32, message = "重要程度长度不能超过 32 个字符")
    private String level;

    /**
     * 投递范围（ALL / DEPT / ROLE / USER）
     */
    @NotBlank(message = "投递范围不能为空")
    @Size(max = 32, message = "投递范围长度不能超过 32 个字符")
    private String targetType;

    /**
     * 目标主键列表（ALL 时忽略，非全员时至少包含一个有效主键）
     */
    private List<Long> targetIds;

    /**
     * 可选站内跳转相对路径（须以单斜杠开头，禁外链、双斜杠、路径穿越或查询参数）
     */
    @Size(max = 255, message = "站内跳转路径长度不能超过 255 个字符")
    private String bizUrl;

    /**
     * 提交动作类型：DRAFT（默认保存草稿）、PUBLISH（立即发布）、SCHEDULE（定时发布）
     */
    @Size(max = 16, message = "提交动作标识长度不能超过 16 个字符")
    private String publishAction;

    /**
     * 计划定时发布时间（当 publishAction 为 SCHEDULE 时必填且须晚于当前时间）
     */
    @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime publishTime;
}
