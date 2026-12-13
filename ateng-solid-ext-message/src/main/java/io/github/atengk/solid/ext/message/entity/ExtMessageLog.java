package io.github.atengk.solid.ext.message.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.annotation.FieldEncrypt;
import io.github.atengk.boot.mybatisplus.entity.BaseIdEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import io.github.atengk.boot.mybatisplus.handler.StrictEncryptTypeHandler;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 单目标消息发送台账与不可变重发记录实体（映射 {@code ext_message_log}，{@code receiverEncrypted} 与 {@code resendPayloadJson} 启用严格加密）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = {"receiverEncrypted", "resendPayloadJson"})
@TableName(value = "ext_message_log", autoResultMap = true)
public class ExtMessageLog extends BaseIdEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 发起租户主键（平台共享兜底发信亦记入发起租户）
     */
    private Long tenantId;

    /**
     * 同批次共享发送批次号
     */
    private String batchId;

    /**
     * 重发链根日志主键（首发送时等于自身 id）
     */
    private Long rootLogId;

    /**
     * 本次重发直接来源的上一条失败日志主键
     */
    private Long retryFromLogId;

    /**
     * 实际投递渠道主键（解析失败时可空）
     */
    private Long channelId;

    /**
     * 实际投递渠道编码冗余
     */
    private String channelCode;

    /**
     * 实际渠道所属租户主键（自有等于 tenantId，平台兜底为 0）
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
     * 使用模板编码冗余
     */
    private String templateCode;

    /**
     * 目标类型（PHONE / EMAIL / USER_ID / ROBOT）
     */
    private String receiverType;

    /**
     * 解析自系统内部用户时的用户主键
     */
    private Long receiverUserId;

    /**
     * 脱敏收件人展示串（如 138****1234 / a***@example.com / 群名称）
     */
    private String receiverMasked;

    /**
     * 加密存储的真实目标地址（仅非测试失败可重发行落库，永不出库至 VO）
     */
    @FieldEncrypt(failOnDecryptError = true)
    @TableField(typeHandler = StrictEncryptTypeHandler.class)
    private String receiverEncrypted;

    /**
     * 渲染后标题或邮件主题摘要
     */
    private String renderedSubject;

    /**
     * 脱敏/安全清洗后的渲染正文截断摘要（<= 4096 字符）
     */
    private String renderedSnippet;

    /**
     * 严格加密的重发上下文 JSON（仅 isTest = 0 且可重发 FAILED 行落库，<= 64KB）
     */
    @FieldEncrypt(failOnDecryptError = true)
    @TableField(typeHandler = StrictEncryptTypeHandler.class)
    private String resendPayloadJson;

    /**
     * 发送状态（SUCCESS / FAILED）
     */
    private String status;

    /**
     * 失败错误码
     */
    private String errorCode;

    /**
     * 脱敏失败原因摘要
     */
    private String errorMessage;

    /**
     * 第三方网关返回消息回执主键
     */
    private String providerMsgId;

    /**
     * 外部投递耗时（毫秒）
     */
    private Long durationMs;

    /**
     * 是否管理台试发或连通性测试（0 正式，1 测试；测试行禁止重发）
     */
    private Integer isTest;

    /**
     * 是否具备重发资格（0 否，1 是）
     */
    private Integer retryable;

    /**
     * 根记录累计已发起重发次数（上限 3）
     */
    private Integer retryCount;

    /**
     * 重发链是否已由后续重发成功闭环（0 未闭环，1 已闭环禁止再重发）
     */
    private Integer retryResolved;

    /**
     * 调用方业务类型标签
     */
    private String bizType;

    /**
     * 调用方业务单据主键
     */
    private String bizId;

    /**
     * 链路追踪标识
     */
    private String traceId;

    /**
     * 触发人或系统账号
     */
    private String createBy;

    /**
     * 记录创建时间
     */
    private LocalDateTime createTime;

    /**
     * 记录更新时间
     */
    private LocalDateTime updateTime;
}
