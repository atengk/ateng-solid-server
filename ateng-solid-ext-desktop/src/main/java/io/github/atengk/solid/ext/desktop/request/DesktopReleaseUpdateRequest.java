package io.github.atengk.solid.ext.desktop.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 平台桌面端编辑版本发布请求参数。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
public class DesktopReleaseUpdateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 发布通道（可选，缺省保留原值）
     */
    @Size(max = 16, message = "发布通道长度不能超过 16")
    private String channel;

    /**
     * 目标系统（可选，缺省保留原值）
     */
    @Size(max = 16, message = "目标系统长度不能超过 16")
    private String target;

    /**
     * 目标架构（可选，缺省保留原值）
     */
    @Size(max = 16, message = "目标架构长度不能超过 16")
    private String arch;

    /**
     * 标准 SemVer 2.0 版本号
     */
    @NotBlank(message = "版本号不能为空")
    @Size(max = 32, message = "版本号长度不能超过 32")
    private String version;

    /**
     * 可选最低兼容 SemVer 2.0 版本号（传空可清除最低兼容限制）
     */
    @Size(max = 32, message = "最低兼容版本号长度不能超过 32")
    private String minSupportedVersion;

    /**
     * 安装包外部安全下载地址
     */
    @NotBlank(message = "安装包下载地址不能为空")
    @Size(max = 1024, message = "安装包下载地址长度不能超过 1024")
    private String downloadUrl;

    /**
     * Tauri Ed25519 minisign Base64 签名文本
     */
    @NotBlank(message = "Ed25519 签名文本不能为空")
    @Size(max = 2048, message = "Ed25519 签名文本长度不能超过 2048")
    private String signature;

    /**
     * 版本更新说明（传空可清空）
     */
    @Size(max = 8000, message = "更新说明长度不能超过 8000")
    private String releaseNotes;

    /**
     * 发布状态（可选，缺省保留原状态）
     */
    @Min(value = 0, message = "发布状态只能为 0 或 1")
    @Max(value = 1, message = "发布状态只能为 0 或 1")
    private Integer status;

    /**
     * 内部备注（传空可清空）
     */
    @Size(max = 255, message = "备注长度不能超过 255")
    private String remark;
}
