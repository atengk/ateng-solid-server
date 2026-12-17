package io.github.atengk.solid.ext.ai.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseIdEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 知识切片与持久向量载荷无软删物理实体（映射 {@code ext_ai_kb_chunk}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = {"content", "embeddingVectorB64"})
@TableName("ext_ai_kb_chunk")
public class ExtAiKbChunk extends BaseIdEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 所属知识库主键
     */
    private Long kbId;

    /**
     * 所属文档主键
     */
    private Long docId;

    /**
     * 所属索引版本号
     */
    private Integer indexVersion;

    /**
     * 文档内切片序号（1-based）
     */
    private Integer chunkNo;

    /**
     * 切片正文文本
     */
    private String content;

    /**
     * 估算 Token 数量
     */
    private Integer tokenCount;

    /**
     * 小端 {@code float32[]} 字节序编码的 Base64 向量载荷（{@code db} 模式持久化，{@code BM25_ONLY} 可空）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String embeddingVectorB64;

    /**
     * 向量维度（{@code BM25_ONLY} 时为 0）
     */
    private Integer embeddingDimension;

    /**
     * 附加元数据 JSON（含文档名、页码、标题路径等）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String metadataJson;

    /**
     * 启用状态（1 启用，0 禁用）
     */
    private Integer enabled;

    /**
     * 创建时间
     */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
