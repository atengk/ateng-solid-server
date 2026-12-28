package io.github.atengk.solid.ext.member.storage.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 后台新增原生 App 版本请求参数（平台枚举、构建号范围与下载协议白名单由服务层统一校验并抛出 {@code 127031}）。
 *
 * @author Ateng
 * @since 2026-12-28
 */
@Data
public class MemberAppVersionCreateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 运行平台（ANDROID / IOS）
     */
    @NotBlank(message = "运行平台不能为空")
    @Size(max = 16, message = "运行平台长度不能超过 16")
    private String platform;

    /**
     * 展示版本号（如 1.2.0）
     */
    @NotBlank(message = "展示版本号不能为空")
    @Size(max = 32, message = "展示版本号长度不能超过 32")
    private String versionName;

    /**
     * 正整数构建号
     */
    @NotNull(message = "版本构建号不能为空")
    private Integer versionCode;

    /**
     * 最低兼容构建号（须大于 0 且小于等于 {@code versionCode}）
     */
    @NotNull(message = "最低兼容构建号不能为空")
    private Integer minSupportedCode;

    /**
     * 更新日志说明
     */
    @Size(max = 1000, message = "更新日志长度不能超过 1000")
    private String updateLog;

    /**
     * 合规下载或应用商店外链（仅允许 https:// / itms-apps:// / market://）
     */
    @NotBlank(message = "下载链接不能为空")
    @Size(max = 512, message = "下载链接长度不能超过 512")
    private String downloadUrl;

    /**
     * 初始状态（0已发布 1草稿或下线，缺省默认 1 草稿）
     */
    @Min(value = 0, message = "状态值只能为 0 或 1")
    @Max(value = 1, message = "状态值只能为 0 或 1")
    private Integer status;

    /**
     * 内部备注说明
     */
    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
}
