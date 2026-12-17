package io.github.atengk.solid.ext.ai.entity;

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
import java.time.LocalDateTime;

/**
 * 强隐私个人对话会话实体（映射 {@code ext_ai_session}，仅 {@code (tenant_id, user_id)} 本人可见与读写）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_ai_session")
public class ExtAiSession extends BaseFullEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 唯一归属用户主键
     */
    private Long userId;

    /**
     * 所属企业助手主键
     */
    private Long assistantId;

    /**
     * 会话标题
     */
    private String title;

    /**
     * 会话内临时切换覆盖的对话模型主键
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long overrideModelId;

    /**
     * 有效消息计数
     */
    private Integer messageCount;

    /**
     * 最近一条消息交互时间
     */
    private LocalDateTime lastMessageTime;

    /**
     * 是否置顶（0 否，1 是）
     */
    private Integer pinned;
}
