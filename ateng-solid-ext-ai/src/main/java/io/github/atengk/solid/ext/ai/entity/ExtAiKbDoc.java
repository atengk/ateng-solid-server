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
 * 知识库文档与异步摄取租约状态实体（映射 {@code ext_ai_kb_doc}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true, exclude = {"manualContent"})
@TableName("ext_ai_kb_doc")
public class ExtAiKbDoc extends BaseFullEntity implements TenantAware<Long> {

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
     * 来源类型（FILE / MANUAL_TEXT）
     */
    private String sourceType;

    /**
     * 文档标题或文件名
     */
    private String docName;

    /**
     * 文档格式（PDF / DOCX / XLSX / TXT / MD）
     */
    private String fileFormat;

    /**
     * 正式归档存储对象键（{@code ext-ai/kb/...}，手工文本可为空）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String objectKey;

    /**
     * 文件或正文原始字节数
     */
    private Long fileSize;

    /**
     * 文档内容小写 SHA-256 摘要（同库防重唯一）
     */
    private String docHash;

    /**
     * 手工录入纯文本 / Markdown 原始内容（索引重建复用）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String manualContent;

    /**
     * 解析摄取状态（PENDING / INDEXING / READY / FAILED）
     */
    private String parseStatus;

    /**
     * 当前索引版本下有效切片数量
     */
    private Integer chunkCount;

    /**
     * 摄取失败或租约超时提示说明
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String errorMessage;

    /**
     * 最近完成摄取的索引版本号
     */
    private Integer indexVersion;

    /**
     * 当前持有摄取租约的节点实例标识
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String leaseOwner;

    /**
     * 摄取分布式租约过期时刻
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime leaseExpireAt;
}
