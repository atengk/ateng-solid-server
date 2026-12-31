package io.github.atengk.solid.ext.portal.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseLogicEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 门户统一 6 类公开内容聚合主表实体（映射逻辑删除表 {@code ext_portal_entry}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_portal_entry")
public class ExtPortalEntry extends BaseLogicEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 内容类型（{@code PAGE}/{@code PRODUCT}/{@code CASE}/{@code NEWS}/{@code NOTICE}/{@code DOC}）
     */
    private String entryType;

    /**
     * 所属分类或帮助文档目录主键
     */
    private Long categoryId;

    /**
     * 语义化 URL Slug（同租户同类型未删唯一）
     */
    private String slug;

    /**
     * 封面图相对对象键或 HTTPS 外链
     */
    private String coverKey;

    /**
     * 单行四态发布状态（{@code DRAFT}/{@code SCHEDULED}/{@code PUBLISHED}/{@code OFFLINE}）
     */
    private String status;

    /**
     * 计划发布时间或实际发布时间
     */
    private LocalDateTime publishTime;

    /**
     * 是否置顶（1是 0否）
     */
    private Integer isPinned;

    /**
     * 是否精选推荐（1是 0否）
     */
    private Integer isFeatured;

    /**
     * 排序号（升序）
     */
    private Integer sort;

    /**
     * 累计阅读量（由异步计数引擎批量回库）
     */
    private Long viewCount;

    /**
     * 语种无关结构化扩展 JSON（如 {@code relatedCaseIds}/{@code relatedProductIds}/{@code relatedDownloadIds} 及安全外链）
     */
    private String extraJson;
}
