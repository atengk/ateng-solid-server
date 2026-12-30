package io.github.atengk.solid.ext.document.vo;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.atengk.solid.ext.document.model.DocPrintPresetDTO;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 文档模板分页列表项视图。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DocTemplatePageItemVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 模板主键
     */
    private Long id;

    /**
     * 归属租户主键
     */
    private Long tenantId;

    /**
     * 租户内唯一模板编码
     */
    private String templateCode;

    /**
     * 模板显示名称
     */
    private String templateName;

    /**
     * 模板格式类型（WORD_DOCX / PDF_FORM）
     */
    private String templateType;

    /**
     * 业务分类标签
     */
    private String category;

    /**
     * 说明摘要
     */
    private String description;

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
     * 模板版本号
     */
    private Integer templateRevision;

    /**
     * 默认保留策略
     */
    private String defaultRetentionPolicy;

    /**
     * 模板级本机打印预设（未配置时为 {@code null}）
     */
    private DocPrintPresetDTO printPreset;

    /**
     * 是否向业务租户只读共享
     */
    private Boolean platformShared;

    /**
     * 是否为平台共享来源（前端只读徽标判定依据）
     */
    @JsonProperty("isShared")
    private Boolean shared;

    /**
     * 当前工作租户是否具备管理/编辑/删除权限（跨租户消费平台共享模板时恒为 false）
     */
    private Boolean canManage;

    /**
     * 状态（0 启用，1 停用）
     */
    private Integer status;

    /**
     * 是否启用态
     */
    private Boolean enabled;

    /**
     * 乐观锁版本号
     */
    private Integer version;

    /**
     * 创建人
     */
    private String createBy;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
