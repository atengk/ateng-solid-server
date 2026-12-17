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
 * AI 知识库定义与索引版本管理实体（映射 {@code ext_ai_kb}，严格租户隔离且严禁跨租户共享）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_ai_kb")
public class ExtAiKb extends BaseFullEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 租户内唯一编码（创建后不可变）
     */
    private String kbCode;

    /**
     * 知识库名称
     */
    private String kbName;

    /**
     * 描述说明
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String description;

    /**
     * 检索模式（HYBRID / BM25_ONLY）
     */
    private String retrievalMode;

    /**
     * 绑定嵌入模型主键（HYBRID 模式必填，常规编辑不可直改）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long embeddingModelId;

    /**
     * 创建或上次重建完成时锁定的向量维度快照
     */
    private Integer embeddingDimension;

    /**
     * 分段器类型（RECURSIVE / MARKDOWN_HEADER）
     */
    private String splitterType;

    /**
     * 默认分段大小
     */
    private Integer chunkSize;

    /**
     * 默认分段重叠大小
     */
    private Integer chunkOverlap;

    /**
     * 当前线上激活索引版本号
     */
    private Integer activeIndexVersion;

    /**
     * 重建中目标索引版本号（IDLE/FAILED 时为空）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer rebuildingIndexVersion;

    /**
     * 重建状态（IDLE / REBUILDING / FAILED）
     */
    private String rebuildStatus;

    /**
     * 可见范围（ALL_TENANT / SPECIFIED_DEPT_ROLE / PRIVATE）
     */
    private String visibilityScope;

    /**
     * 授权部门 ID JSON 数组
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String visibilityDeptIdsJson;

    /**
     * 授权角色 ID JSON 数组
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String visibilityRoleIdsJson;

    /**
     * 创建人或私有库归属人用户主键
     */
    private Long ownerUserId;

    /**
     * 冗余有效文档计数
     */
    private Integer docCount;

    /**
     * 激活版本有效切片计数
     */
    private Integer chunkCount;

    /**
     * 状态（0 启用，1 停用）
     */
    private Integer status;
}
