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
 * 门户站点配置主表实体（1:1 绑定租户，映射无软删表 {@code ext_portal_site}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_portal_site")
public class ExtPortalSite extends BaseEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键（0 为平台默认租户，全局唯一）
     */
    private Long tenantId;

    /**
     * 全局唯一站点编码（默认对齐 {@code tenant_code}，用于受控兜底路由解析）
     */
    private String siteCode;

    /**
     * 权威主域名冗余快照（Canonical 与 Sitemap 绝对链接唯一真源）
     */
    private String primaryDomain;

    /**
     * 站点状态（1在线 0维护下线）
     */
    private Integer status;

    /**
     * 默认语种编码（BCP-47，默认 {@code zh-CN}）
     */
    private String defaultLocale;

    /**
     * 已启用语种数组 JSON（如 {@code ["zh-CN","en-US"]}）
     */
    private String enabledLocalesJson;

    /**
     * 动态主题主色（{@code #RRGGBB}）
     */
    private String themePrimaryColor;

    /**
     * 默认配色模式（{@code system} / {@code light} / {@code dark}）
     */
    private String defaultColorMode;

    /**
     * 浅色 Logo 对象键或 HTTPS 外链
     */
    private String logoKey;

    /**
     * 深色 Logo 对象键或 HTTPS 外链
     */
    private String darkLogoKey;

    /**
     * 站点 Favicon 对象键或 HTTPS 外链
     */
    private String faviconKey;

    /**
     * ICP 备案号
     */
    private String icpNumber;

    /**
     * ICP 备案外链
     */
    private String icpUrl;

    /**
     * 公网安备号
     */
    private String policeNumber;

    /**
     * 公网安备外链
     */
    private String policeUrl;

    /**
     * 对外联系邮箱
     */
    private String contactEmail;

    /**
     * 对外联系电话
     */
    private String contactPhone;

    /**
     * 社媒外链数组 JSON
     */
    private String socialLinksJson;

    /**
     * 新留资站内信接收人用户 ID 数组 JSON
     */
    private String leadNotifyUserIdsJson;

    /**
     * 新留资外部消息触达模板编码
     */
    private String leadMessageTemplateCode;

    /**
     * 新留资外部消息接收目标 JSON
     */
    private String leadMessageReceiversJson;

    /**
     * 缓存与强 {@code ETag} 乐观递增版本号
     */
    private Long siteVersion;
}
