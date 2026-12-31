package io.github.atengk.solid.ext.portal.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;

/**
 * 门户内容条目多语种正文、本地化扩展与 SEO 从表实体（映射无软删物理删除表 {@code ext_portal_entry_i18n}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_portal_entry_i18n")
public class ExtPortalEntryI18n extends BaseEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 关联内容条目主键
     */
    private Long entryId;

    /**
     * 语种编码（BCP-47）
     */
    private String localeCode;

    /**
     * 条目标题
     */
    private String title;

    /**
     * 摘要
     */
    private String summary;

    /**
     * 规范纯 Markdown 权威正文（上限 512KB）
     */
    private String contentMd;

    /**
     * 强本地化扩展 JSON（产品规格参数表、案例客户名与量化指标、新闻标签与来源等）
     */
    private String extraI18nJson;

    /**
     * SEO 覆盖标题
     */
    private String seoTitle;

    /**
     * SEO 描述
     */
    private String seoDescription;

    /**
     * SEO 关键词
     */
    private String seoKeywords;
}
