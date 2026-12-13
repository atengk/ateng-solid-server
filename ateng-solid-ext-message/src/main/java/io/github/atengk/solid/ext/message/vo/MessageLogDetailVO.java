package io.github.atengk.solid.ext.message.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 消息发送台账详情视图对象（展示安全正文摘要与完整重发链信息，严禁出库 {@code receiverEncrypted} 与 {@code resendPayloadJson}）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
public class MessageLogDetailVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 台账主键
     */
    private Long id;

    /**
     * 发起租户主键
     */
    private Long tenantId;

    /**
     * 所属批次号
     */
    private String batchId;

    /**
     * 重发链根日志主键
     */
    private Long rootLogId;

    /**
     * 重发来源失败日志主键
     */
    private Long retryFromLogId;

    /**
     * 实际投递渠道主键
     */
    private Long channelId;

    /**
     * 实际投递渠道编码
     */
    private String channelCode;

    /**
     * 渠道归属租户主键（0 代表平台共享兜底）
     */
    private Long channelTenantId;

    /**
     * 通道类型
     */
    private String channelType;

    /**
     * 使用模板主键
     */
    private Long templateId;

    /**
     * 使用模板编码
     */
    private String templateCode;

    /**
     * 目标类型（PHONE / EMAIL / USER_ID / ROBOT）
     */
    private String receiverType;

    /**
     * 解析自系统用户时的用户主键
     */
    private Long receiverUserId;

    /**
     * 脱敏收件人展示串
     */
    private String receiverMasked;

    /**
     * 渲染后标题或邮件主题摘要
     */
    private String renderedSubject;

    /**
     * 脱敏/安全截断的渲染正文摘要
     */
    private String renderedSnippet;

    /**
     * 发送状态（SUCCESS / FAILED）
     */
    private String status;

    /**
     * 失败错误码
     */
    private String errorCode;

    /**
     * 脱敏失败摘要
     */
    private String errorMessage;

    /**
     * 第三方回执编号
     */
    private String providerMsgId;

    /**
     * 投递耗时（毫秒）
     */
    private Long durationMs;

    /**
     * 是否测试发送（0 正式，1 测试）
     */
    private Integer isTest;

    /**
     * 是否具备重发资格（0 否，1 是）
     */
    private Integer retryable;

    /**
     * 根记录累计重发次数
     */
    private Integer retryCount;

    /**
     * 重发链是否已由后续重发成功闭环（0 未闭环，1 已闭环）
     */
    private Integer retryResolved;

    /**
     * 当前行是否允许触发人工重发
     */
    private Boolean canResend;

    /**
     * 业务类型标签
     */
    private String bizType;

    /**
     * 业务单据主键
     */
    private String bizId;

    /**
     * 链路追踪标识
     */
    private String traceId;

    /**
     * 触发操作人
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
