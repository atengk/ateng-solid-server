package io.github.atengk.solid.ext.message.request;

import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;
import java.util.Map;

/**
 * 管理台手动发送或试发消息请求参数。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
public class MessageManualSendRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 消息模板主键（与 {@code templateCode} 二选一，优先使用）
     */
    private Long templateId;

    /**
     * 消息模板唯一编码（当 {@code templateId} 为空时必填）
     */
    @Size(max = 64, message = "模板编码长度不能超过 64")
    private String templateCode;

    /**
     * 显式指定渠道主键（可选；优先级高于模板绑定与默认渠道）
     */
    private Long channelId;

    /**
     * 显式指定渠道编码（可选）
     */
    @Size(max = 64, message = "渠道编码长度不能超过 64")
    private String channelCode;

    /**
     * 显式目标地址列表（短信为手机号、邮件为邮箱地址）
     */
    private List<String> receivers;

    /**
     * 选定的系统内部用户主键列表（由后端安全解析联系地址）
     */
    private List<Long> userIds;

    /**
     * 扁平模板变量键值映射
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
     * 群机器人是否触发全员提醒（测试模式下强制禁止）
     */
    private Boolean mentionAll;

    /**
     * 是否试发测试模式（默认 false；为 true 时禁 @all 且台账标记 is_test=1 禁止重发）
     */
    private Boolean isTest;

    /**
     * 可选业务标签
     */
    @Size(max = 64, message = "业务类型长度不能超过 64")
    private String bizType;

    /**
     * 可选业务单据主键
     */
    @Size(max = 64, message = "业务主键长度不能超过 64")
    private String bizId;

    @Override
    public String toString() {
        return "MessageManualSendRequest[templateId=" + templateId
                + ", templateCode=" + templateCode
                + ", channelId=" + channelId
                + ", channelCode=" + channelCode
                + ", receiverCount=" + (receivers != null ? receivers.size() : 0)
                + ", userIdCount=" + (userIds != null ? userIds.size() : 0)
                + ", variableKeys=" + (variables != null ? variables.keySet() : "[]")
                + ", mentionAll=" + mentionAll
                + ", isTest=" + isTest + "]";
    }
}
