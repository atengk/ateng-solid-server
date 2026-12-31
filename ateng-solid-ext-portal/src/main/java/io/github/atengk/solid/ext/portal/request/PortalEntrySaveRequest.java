package io.github.atengk.solid.ext.portal.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.util.List;
import java.util.Map;

/**
 * 门户统一 6 类公开内容与帮助文档新增/编辑请求参数（严格分离主表跨语种扩展与译表本地化扩展）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
public class PortalEntrySaveRequest {

    /**
     * 内容类型（内容管理接口支持 {@code PAGE}/{@code PRODUCT}/{@code CASE}/{@code NEWS}/{@code NOTICE}；文档接口自动锁定 {@code DOC}）
     */
    private String entryType;

    /**
     * 可选所属分类或帮助文档目录主键
     */
    private Long categoryId;

    /**
     * 语义化 URL Slug（同类型下唯一，小写字母、数字与连字符，1~128 位）
     */
    @NotBlank(message = "URL Slug 不能为空")
    @Size(max = 128, message = "URL Slug 长度不能超过 128 个字符")
    private String slug;

    /**
     * 可选封面图相对对象键或合法 HTTPS 外链（严禁临时预签名 URL）
     */
    @Size(max = 512, message = "封面图键长度不能超过 512 个字符")
    private String coverKey;

    /**
     * 是否置顶（1是 0否，默认 0）
     */
    private Integer isPinned = 0;

    /**
     * 是否精选推荐（1是 0否，默认 0）
     */
    private Integer isFeatured = 0;

    /**
     * 排序号（升序，默认 0）
     */
    private Integer sort = 0;

    /**
     * 主表跨语种结构化扩展（如 {@code relatedCaseIds}/{@code relatedProductIds}/{@code relatedDownloadIds}、安全外链）
     */
    private Map<String, Object> extra;

    /**
     * 多语种正文、本地化扩展与 SEO 译文列表（至少填写一种语种）
     */
    @Valid
    @NotEmpty(message = "请至少填写一种语种的标题与 Markdown 正文")
    private List<EntryI18nItem> translations;

    /**
     * 单语种内容译文与本地化扩展明细。
     */
    @Getter
    @Setter
    public static class EntryI18nItem {

        /**
         * 语种编码（BCP-47）
         */
        @NotBlank(message = "语种编码不能为空")
        @Size(max = 16, message = "语种编码长度不能超过 16 个字符")
        private String localeCode;

        /**
         * 标题
         */
        @NotBlank(message = "标题不能为空")
        @Size(max = 255, message = "标题长度不能超过 255 个字符")
        private String title;

        /**
         * 摘要
         */
        @Size(max = 1000, message = "摘要长度不能超过 1000 个字符")
        private String summary;

        /**
         * 规范纯 Markdown 权威正文（单语种上限 512KB，原样保存不经纯文本 XSS 转义破坏代码块）
         */
        @NotBlank(message = "Markdown 正文不能为空")
        private String contentMd;

        /**
         * 强本地化扩展结构（产品规格参数表 {@code specs}、案例客户名 {@code companyName} 与量化指标 {@code metrics}、新闻 {@code tags}/{@code sourceName} 等）
         */
        private Map<String, Object> extraI18n;

        /**
         * SEO 覆盖标题
         */
        @Size(max = 255, message = "SEO 标题长度不能超过 255 个字符")
        private String seoTitle;

        /**
         * SEO 描述
         */
        @Size(max = 512, message = "SEO 描述长度不能超过 512 个字符")
        private String seoDescription;

        /**
         * SEO 关键词
         */
        @Size(max = 512, message = "SEO 关键词长度不能超过 512 个字符")
        private String seoKeywords;
    }
}
