package io.github.atengk.solid.ext.portal.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/**
 * 门户匿名商机留资提交请求参数（手机与邮箱至少填写一项，含隐藏蜜罐与场景隔离图形验证码字段）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
public class PortalLeadSubmitRequest {

    /**
     * 咨询类型（{@code DEMO}/{@code LICENSE}/{@code CUSTOM}/{@code OTHER}，默认 {@code DEMO}）
     */
    @Size(max = 16, message = "咨询类型长度不能超过 16 个字符")
    private String leadType = "DEMO";

    /**
     * 可选意向产品 Slug
     */
    @Size(max = 128, message = "意向产品编码长度不能超过 128 个字符")
    private String productSlug;

    /**
     * 联系人姓名（必填）
     */
    @NotBlank(message = "联系人姓名不能为空")
    @Size(max = 64, message = "联系人姓名长度不能超过 64 个字符")
    private String contactName;

    /**
     * 企业或组织名称（必填）
     */
    @NotBlank(message = "企业或组织名称不能为空")
    @Size(max = 128, message = "企业或组织名称长度不能超过 128 个字符")
    private String companyName;

    /**
     * 可选联系电话（与 {@code email} 至少填写一项）
     */
    @Size(max = 32, message = "联系电话长度不能超过 32 个字符")
    private String phone;

    /**
     * 可选企业邮箱（与 {@code phone} 至少填写一项）
     */
    @Size(max = 128, message = "企业邮箱长度不能超过 128 个字符")
    private String email;

    /**
     * 业务需求简述
     */
    @Size(max = 2000, message = "业务需求简述不能超过 2000 个字符")
    private String requirement;

    /**
     * 来源页面路径
     */
    @Size(max = 255, message = "来源页面路径不能超过 255 个字符")
    private String sourcePage;

    /**
     * 提交语种
     */
    @Size(max = 16, message = "提交语种长度不能超过 16 个字符")
    private String sourceLocale;

    /**
     * UTM 来源
     */
    @Size(max = 64, message = "utmSource 长度不能超过 64 个字符")
    private String utmSource;

    /**
     * UTM 媒介
     */
    @Size(max = 64, message = "utmMedium 长度不能超过 64 个字符")
    private String utmMedium;

    /**
     * UTM 活动
     */
    @Size(max = 64, message = "utmCampaign 长度不能超过 64 个字符")
    private String utmCampaign;

    /**
     * 隐藏反机器人蜜罐字段（正常前端隐藏留空；爬虫填写时服务端返回静默假成功且零落库零发通知）
     */
    @Size(max = 255)
    private String websiteTrap;

    /**
     * 场景隔离图形验证码键（开启留资验证码时必填）
     */
    @Size(max = 128)
    private String captchaKey;

    /**
     * 用户输入的图形验证码文本（开启留资验证码时必填）
     */
    @Size(max = 32)
    private String captchaCode;
}
