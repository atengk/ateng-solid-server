package io.github.atengk.solid.ext.document.entity;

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
 * 文档中心多租户模板定义实体（映射 {@code ext_doc_template}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_doc_template")
public class ExtDocTemplate extends BaseFullEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 租户内唯一模板编码（创建后不可变）
     */
    private String templateCode;

    /**
     * 模板显示名称
     */
    private String templateName;

    /**
     * 模板源格式类型（WORD_DOCX / PDF_FORM，创建后不可变）
     */
    private String templateType;

    /**
     * 业务分类标签（如合同、证明、票据）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String category;

    /**
     * 说明摘要
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String description;

    /**
     * 模板源对象存储键（doc/template/...）
     */
    private String objectKey;

    /**
     * 原始上传文件名
     */
    private String originalFilename;

    /**
     * 源文件字节数
     */
    private Long fileSize;

    /**
     * 源文件 SHA-256 摘要
     */
    private String fileSha256;

    /**
     * 模板文件版本号（每次覆写上传文件单调递增）
     */
    private Integer templateRevision;

    /**
     * 逆向抽取与配置后的变量元数据 JSON 数组
     */
    private String fieldSchemaJson;

    /**
     * 模板级本机打印预设 JSON（允许清空为 null）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String printPresetJson;

    /**
     * 默认生成产物保留策略（TRIAL_TEMP / STANDARD / PERMANENT）
     */
    private String defaultRetentionPolicy;

    /**
     * 是否向业务租户只读共享（0 否，1 是；仅平台零租户可设为 1）
     */
    private Integer platformShared;

    /**
     * 状态（0 启用，1 停用）
     */
    private Integer status;
}
