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
 * 门户站点多语种品牌与 SEO 从表实体（映射无软删表 {@code ext_portal_site_i18n}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_portal_site_i18n")
public class ExtPortalSiteI18n extends BaseEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 关联站点主键
     */
    private Long siteId;

    /**
     * 语种编码（BCP-47）
     */
    private String localeCode;

    /**
     * 站点名称
     */
    private String siteName;

    /**
     * 站点短定位副标
     */
    private String siteTagline;

    /**
     * 品牌口号
     */
    private String slogan;

    /**
     * SEO 标题后缀
     */
    private String seoTitleSuffix;

    /**
     * 默认 SEO 描述
     */
    private String seoDescription;

    /**
     * 默认 SEO 关键词
     */
    private String seoKeywords;

    /**
     * 办公地址
     */
    private String contactAddress;

    /**
     * 页脚版权声明
     */
    private String copyrightText;

    /**
     * 页脚品牌简介
     */
    private String footerSummary;
}
