package io.github.atengk.solid.ext.message.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;
import java.util.Map;

/**
 * 不可变重发上下文快照模型（仅当正式发送失败且可重发时加密落库于 {@code resend_payload_json}）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
public class MessageResendPayload implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 通道类型（WECOM / DINGTALK / FEISHU / SMS / EMAIL）
     */
    private String channelType;

    /**
     * 初次发送解析命中的渠道主键
     */
    private Long channelId;

    /**
     * 初次发送解析命中的渠道编码
     */
    private String channelCode;

    /**
     * 渠道所属租户主键（自有等于发起租户，平台兜底为 0）
     */
    private Long channelTenantId;

    /**
     * 使用模板主键
     */
    private Long templateId;

    /**
     * 使用模板所属租户主键
     */
    private Long templateTenantId;

    /**
     * 使用模板编码
     */
    private String templateCode;

    /**
     * 正文体裁（TEXT / MARKDOWN / CARD / HTML）
     */
    private String contentType;

    /**
     * 云短信厂商审核模板标识
     */
    private String providerTemplateId;

    /**
     * 冻结的渲染后标题或邮件主题
     */
    private String renderedSubject;

    /**
     * 冻结的渲染后正文内容
     */
    private String renderedContent;

    /**
     * 冻结的渲染后交互卡片扩展配置
     */
    private MessageCardConfig renderedCard;

    /**
     * 短信模板变量有序声明键名列表
     */
    private List<String> smsParamOrder;

    /**
     * 扁平模板变量键值映射（短信位置/命名参数重发复用）
     */
    private Map<String, String> variables;

    /**
     * 群机器人 {@code @} 提醒手机号列表
     */
    private List<String> mentionMobiles;

    /**
     * 群机器人 {@code @} 提醒用户标识列表
     */
    private List<String> mentionUserIds;

    /**
     * 群机器人是否触发全员提醒
     */
    private boolean mentionAll;

    /**
     * 上游业务域标签
     */
    private String bizType;

    /**
     * 上游业务单据主键
     */
    private String bizId;

    @Override
    public String toString() {
        return "MessageResendPayload[channelType=" + channelType
                + ", channelId=" + channelId
                + ", channelCode=" + channelCode
                + ", channelTenantId=" + channelTenantId
                + ", templateCode=" + templateCode
                + ", contentType=" + contentType
                + ", variableCount=" + (variables != null ? variables.size() : 0)
                + ", mentionAll=" + mentionAll
                + ", bizType=" + bizType
                + ", bizId=" + bizId + "]";
    }
}
