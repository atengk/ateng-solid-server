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

/**
 * 单表多行版本化提示词实体（映射 {@code ext_ai_prompt}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_ai_prompt")
public class ExtAiPrompt extends BaseFullEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 提示词业务编码（同一租户下同一编码对应多版本记录）
     */
    private String promptCode;

    /**
     * 提示词展示名称
     */
    private String promptName;

    /**
     * 业务分类标签
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String category;

    /**
     * 同编码下递增版本号
     */
    private Integer versionNo;

    /**
     * 生命周期标签（DRAFT / CANARY / PROD，同编码至多一行 PROD）
     */
    private String label;

    /**
     * 提示词模板正文（支持 {@code {{var}}} 变量占位符）
     */
    private String content;

    /**
     * 变量元数据 JSON 数组
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String variablesSchemaJson;

    /**
     * 是否平台只读共享（0 否，1 是；仅平台零租户非观察态可设）
     */
    private Integer platformShared;

    /**
     * 状态（0 启用，1 停用）
     */
    private Integer status;

    /**
     * 版本说明备注
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remark;
}
