package io.github.atengk.solid.ext.message.request;

import io.github.atengk.solid.ext.message.model.MessageChannelPublicConfig;
import io.github.atengk.solid.ext.message.model.MessageChannelSecretConfig;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Map;

/**
 * 消息渠道连通性探测或即时试发请求模型（支持传 {@code channelId} 合并后端密文或内联临时配置直测）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Data
public class MessageChannelTestRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 已保存的渠道主键（编辑态测发时传入，可从数据库解密并合并未填写的敏感字段）
     */
    private Long channelId;

    /**
     * 通道类型（内联试测时必填；配合 channelId 时可选）
     */
    @Size(max = 32, message = "通道类型长度不能超过 32")
    private String channelType;

    /**
     * 细分厂商编码（可选）
     */
    @Size(max = 64, message = "厂商编码长度不能超过 64")
    private String providerCode;

    /**
     * 渠道公开配置（支持新建前直测或编辑态覆盖预览）
     */
    private MessageChannelPublicConfig publicConfig;

    /**
     * 渠道敏感凭据（支持新建前直测或编辑态局部覆盖）
     */
    private MessageChannelSecretConfig secretConfig;

    /**
     * 测试收件目标（SMS 必填手机号；EMAIL 为空仅测 SMTP 连通，非空则发送测试邮件；群机器人留空）
     */
    @Size(max = 128, message = "测试接收人长度不能超过 128")
    private String testReceiver;

    /**
     * 可选：短信厂商审核模板 ID（不传则回退渠道 defaultTemplateId）
     */
    @Size(max = 128, message = "短信模板 ID 长度不能超过 128")
    private String providerTemplateId;

    /**
     * 可选：关联系统模板主键（用于在后台审计日志保留模板来源）
     */
    private Long templateId;

    /**
     * 可选：测试发送使用的扁平模板参数（如短信测试参数）
     */
    private Map<String, String> variables;

    /**
     * 可选：自定义测试邮件主题或消息标题
     */
    @Size(max = 255, message = "测试标题长度不能超过 255")
    private String testSubject;

    /**
     * 可选：自定义测试消息正文
     */
    @Size(max = 2000, message = "测试正文长度不能超过 2000")
    private String testContent;
}
