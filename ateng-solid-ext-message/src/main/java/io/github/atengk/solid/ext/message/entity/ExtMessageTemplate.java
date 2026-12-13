package io.github.atengk.solid.ext.message.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseFullEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;

/**
 * 消息模板中心持久层实体（映射 {@code ext_message_template}，支持 4 种体裁、结构化变量 Schema 与乐观锁）。
 *
 * @author Ateng
 * @since 2026-12-13
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_message_template")
public class ExtMessageTemplate extends BaseFullEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键（0 为平台默认租户）
     */
    private Long tenantId;

    /**
     * 模板显示名称
     */
    private String templateName;

    /**
     * 模板唯一编码（租户内唯一，创建后不可变）
     */
    private String templateCode;

    /**
     * 适用通道类型（WECOM / DINGTALK / FEISHU / SMS / EMAIL）
     */
    private String channelType;

    /**
     * 可选绑定的默认渠道主键（可空；强校验同租户与同通道类型）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long channelId;

    /**
     * 正文体裁（TEXT / MARKDOWN / CARD / HTML）
     */
    private String contentType;

    /**
     * 云短信厂商审核模板标识（SMS 通道可用）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String providerTemplateId;

    /**
     * 标题/邮件主题/卡片标题模板（支持扁平 ${var}）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String titleTemplate;

    /**
     * 正文/预览内容模板（仅支持扁平 ${var}）
     */
    private String contentTemplate;

    /**
     * 声明变量 Schema JSON 数组
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String variableSchemaJson;

    /**
     * 交互卡片扩展结构 JSON（headerColor/btnOrientation/按钮列表等）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String cardConfigJson;

    /**
     * 群机器人是否允许显式 @所有人（0 禁止，1 允许）
     */
    private Integer allowMentionAll;

    /**
     * 是否允许作为平台共享兜底模板（0 否，1 是；仅 tenant_id = 0 的 SMS/EMAIL 允许设为 1）
     */
    private Integer platformShared;

    /**
     * 状态（0 正常，1 停用）
     */
    private Integer status;

    /**
     * 备注说明
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remark;
}
