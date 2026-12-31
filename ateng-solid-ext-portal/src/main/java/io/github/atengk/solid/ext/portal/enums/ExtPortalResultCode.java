package io.github.atengk.solid.ext.portal.enums;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 企业官网与内容门户扩展（{@code ext-portal}）独占业务错误码定义（号段 {@code 131000 ~ 131999}，精确覆盖 {@code 131001 ~ 131024} 共 24 项）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@RequiredArgsConstructor
public enum ExtPortalResultCode implements IResultCode {

    /**
     * 门户站点不存在或域名未绑定
     */
    PORTAL_SITE_NOT_FOUND(131001, "门户站点不存在或域名未绑定"),

    /**
     * 门户站点处于维护下线状态
     */
    PORTAL_SITE_MAINTENANCE(131002, "门户站点正在维护中，请稍后访问"),

    /**
     * 站点所属租户已停用、过期或未授权门户套餐
     */
    PORTAL_TENANT_UNAVAILABLE(131003, "站点所属租户不可用或未授权门户服务"),

    /**
     * 请求语种未在当前站点启用
     */
    PORTAL_LOCALE_NOT_ENABLED(131004, "当前站点未启用所请求的语种"),

    /**
     * 域名格式非法、命中禁绑规则或已被其他站点占用
     */
    PORTAL_DOMAIN_INVALID_OR_OCCUPIED(131005, "域名格式不合法、命中禁绑规则或已被其他站点占用"),

    /**
     * 站点存在其他已绑域名时禁止直接删除主域名
     */
    PORTAL_PRIMARY_DOMAIN_DELETE_FORBIDDEN(131006, "站点存在其他已绑域名时禁止直接删除主域名，请先切换主域名"),

    /**
     * 首页区块类型不在白名单内或结构/容量校验未通过
     */
    PORTAL_BLOCK_SCHEMA_INVALID(131007, "首页区块类型不支持或配置结构校验未通过"),

    /**
     * 分类存在子分类或关联未删内容/下载资源禁止删除
     */
    PORTAL_CATEGORY_IN_USE(131008, "分类下存在子分类或关联内容资源，禁止删除"),

    /**
     * 同类型下内容 Slug 已存在
     */
    PORTAL_ENTRY_SLUG_DUPLICATE(131009, "同内容类型下已存在相同的 URL Slug"),

    /**
     * 内容条目不存在、未发布或缺少目标语种译文
     */
    PORTAL_ENTRY_NOT_FOUND(131010, "内容条目不存在、未发布或缺少目标语种译文"),

    /**
     * 定时发布时间不晚于当前时间或状态不允许该流转
     */
    PORTAL_ENTRY_PUBLISH_STATE_INVALID(131011, "发布状态流转非法或定时发布时间必须晚于当前时间"),

    /**
     * 留资图形验证码错误或已失效（与已签收原型严格锁定一致）
     */
    PORTAL_LEAD_CAPTCHA_INVALID(131012, "图形验证码错误或已失效，请刷新后重试"),

    /**
     * 门户商务留资功能已关闭
     */
    PORTAL_LEAD_DISABLED(131013, "当前站点暂未开放商务留资功能"),

    /**
     * 联系电话与企业邮箱不可同时为空
     */
    PORTAL_LEAD_CONTACT_REQUIRED(131014, "联系电话与企业邮箱至少填写一项"),

    /**
     * 同一联系方式短时间内提交过于频繁
     */
    PORTAL_LEAD_CONTACT_RATE_LIMITED(131015, "同一联系方式提交过于频繁，请稍后再试"),

    /**
     * 留资线索不存在或跟进状态流转非法
     */
    PORTAL_LEAD_STATE_INVALID(131016, "留资线索不存在或跟进状态流转不合法"),

    /**
     * 所选跟进人或通知接收人不在当前租户或已停用
     */
    PORTAL_LEAD_ASSIGNEE_INVALID(131017, "所选员工不存在、已停用或不属于当前租户"),

    /**
     * 草稿预览令牌无效、已过期或与目标不匹配
     */
    PORTAL_PREVIEW_TOKEN_INVALID(131018, "草稿预览令牌无效、已过期或与预览目标不匹配"),

    /**
     * 公开资料不存在或已下线
     */
    PORTAL_DOWNLOAD_NOT_FOUND(131019, "公开资料不存在或已下线"),

    /**
     * 上传文件类型不在白名单内或触发裸 SVG / 魔数拦截
     */
    PORTAL_MEDIA_TYPE_NOT_ALLOWED(131020, "文件类型不在白名单内、禁止上传裸 SVG 或文件头校验未通过"),

    /**
     * 上传图片超过 5MB 或公开资料超过 50MB 上限
     */
    PORTAL_MEDIA_SIZE_EXCEEDED(131021, "上传文件体积超出允许上限"),

    /**
     * 链接协议非法或禁止持久化临时预签名地址
     */
    PORTAL_URL_POLICY_VIOLATED(131022, "链接协议不合法或严禁持久化临时预签名地址"),

    /**
     * 导航节点存在子节点禁止删除或超出 2 级层级上限
     */
    PORTAL_NAV_CONSTRAINT_VIOLATED(131023, "导航节点存在子节点禁止删除或超出两级层级上限"),

    /**
     * 站点编码格式非法或已被其他站点占用
     */
    PORTAL_SITE_CODE_INVALID_OR_DUPLICATE(131024, "站点编码格式不合法或已被其他站点占用");

    private final Integer code;
    private final String msg;
}
