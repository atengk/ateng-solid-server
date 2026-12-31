package io.github.atengk.solid.ext.portal.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.util.List;

/**
 * 管理端更新门户站点基础品牌、多语种、备案与留资触达配置请求参数。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
public class PortalSiteUpdateRequest {

    /**
     * 站点唯一编码（2~32 位小写字母、数字、下划线或连字符，可选修改）
     */
    @Size(max = 32, message = "站点编码长度不能超过 32 个字符")
    private String siteCode;

    /**
     * 站点运行状态（1在线 0维护下线）
     */
    private Integer status;

    /**
     * 默认语种编码（如 {@code zh-CN}）
     */
    @NotBlank(message = "默认语种不能为空")
    @Size(max = 16, message = "默认语种长度不能超过 16 个字符")
    private String defaultLocale;

    /**
     * 已启用语种编码列表（至少包含默认语种）
     */
    private List<String> enabledLocales;

    /**
     * 动态主题主色（{@code #RRGGBB}）
     */
    @Size(max = 16, message = "主题主色长度不能超过 16 个字符")
    private String themePrimaryColor;

    /**
     * 默认配色模式（{@code system} / {@code light} / {@code dark}）
     */
    @Size(max = 16, message = "默认配色模式长度不能超过 16 个字符")
    private String defaultColorMode;

    /**
     * 浅色 Logo 对象键或合法 HTTPS 外链
     */
    @Size(max = 512, message = "浅色 Logo 路径不能超过 512 个字符")
    private String logoKey;

    /**
     * 深色 Logo 对象键或合法 HTTPS 外链
     */
    @Size(max = 512, message = "深色 Logo 路径不能超过 512 个字符")
    private String darkLogoKey;

    /**
     * Favicon 对象键或合法 HTTPS 外链
     */
    @Size(max = 512, message = "Favicon 路径不能超过 512 个字符")
    private String faviconKey;

    /**
     * ICP 备案号
     */
    @Size(max = 128, message = "ICP 备案号不能超过 128 个字符")
    private String icpNumber;

    /**
     * ICP 备案跳转链接
     */
    @Size(max = 255, message = "ICP 备案链接不能超过 255 个字符")
    private String icpUrl;

    /**
     * 公网安备号
     */
    @Size(max = 128, message = "公网安备号不能超过 128 个字符")
    private String policeNumber;

    /**
     * 公网安备跳转链接
     */
    @Size(max = 255, message = "公网安备链接不能超过 255 个字符")
    private String policeUrl;

    /**
     * 对外联系邮箱
     */
    @Email(message = "对外联系邮箱格式不合法")
    @Size(max = 128, message = "对外联系邮箱不能超过 128 个字符")
    private String contactEmail;

    /**
     * 对外联系电话
     */
    @Size(max = 64, message = "对外联系电话不能超过 64 个字符")
    private String contactPhone;

    /**
     * 社媒外链列表（最多 12 项）
     */
    @Valid
    @Size(max = 12, message = "社媒外链最多配置 12 项")
    private List<SocialLinkItem> socialLinks;

    /**
     * 新留资站内信接收人用户主键列表（最多 50 人）
     */
    @Size(max = 50, message = "留资站内信接收人最多配置 50 人")
    private List<Long> leadNotifyUserIds;

    /**
     * 新留资外部消息触达模板编码
     */
    @Size(max = 64, message = "外部消息模板编码不能超过 64 个字符")
    private String leadMessageTemplateCode;

    /**
     * 新留资外部消息接收目标列表（最多 50 项）
     */
    @Size(max = 50, message = "外部消息接收目标最多配置 50 项")
    private List<String> leadMessageReceivers;

    /**
     * 站点各语种品牌与 SEO 配置列表
     */
    @Valid
    private List<SiteI18nItem> translations;

    /**
     * 社媒外链配置项。
     */
    @Getter
    @Setter
    public static class SocialLinkItem {

        /**
         * 展示名称（如 GitHub / 微信公众号）
         */
        @NotBlank(message = "社媒名称不能为空")
        @Size(max = 32, message = "社媒名称不能超过 32 个字符")
        private String label;

        /**
         * 图标标识
         */
        @Size(max = 32, message = "图标标识不能超过 32 个字符")
        private String icon;

        /**
         * 安全外部跳转链接
         */
        @NotBlank(message = "社媒链接不能为空")
        @Size(max = 512, message = "社媒链接不能超过 512 个字符")
        private String url;
    }

    /**
     * 单语种站点品牌与 SEO 文案项。
     */
    @Getter
    @Setter
    public static class SiteI18nItem {

        /**
         * 语种编码（BCP-47）
         */
        @NotBlank(message = "译文语种编码不能为空")
        @Size(max = 16, message = "译文语种编码不能超过 16 个字符")
        private String localeCode;

        /**
         * 站点名称
         */
        @NotBlank(message = "站点名称不能为空")
        @Size(max = 128, message = "站点名称不能超过 128 个字符")
        private String siteName;

        /**
         * 站点短定位副标
         */
        @Size(max = 255, message = "站点副标不能超过 255 个字符")
        private String siteTagline;

        /**
         * 品牌口号
         */
        @Size(max = 255, message = "品牌口号不能超过 255 个字符")
        private String slogan;

        /**
         * SEO 标题后缀
         */
        @Size(max = 128, message = "SEO 标题后缀不能超过 128 个字符")
        private String seoTitleSuffix;

        /**
         * 默认 SEO 描述
         */
        @Size(max = 512, message = "SEO 描述不能超过 512 个字符")
        private String seoDescription;

        /**
         * 默认 SEO 关键词
         */
        @Size(max = 512, message = "SEO 关键词不能超过 512 个字符")
        private String seoKeywords;

        /**
         * 办公地址
         */
        @Size(max = 255, message = "办公地址不能超过 255 个字符")
        private String contactAddress;

        /**
         * 页脚版权声明
         */
        @Size(max = 255, message = "版权声明不能超过 255 个字符")
        private String copyrightText;

        /**
         * 页脚品牌简介
         */
        @Size(max = 512, message = "页脚简介不能超过 512 个字符")
        private String footerSummary;
    }
}
