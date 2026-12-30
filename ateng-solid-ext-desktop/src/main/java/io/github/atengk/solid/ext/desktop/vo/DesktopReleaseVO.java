package io.github.atengk.solid.ext.desktop.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 平台桌面端版本发布管理视图对象。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DesktopReleaseVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 版本记录主键（Jackson 序列化为字符串）
     */
    private Long id;

    /**
     * 发布通道（stable / beta）
     */
    private String channel;

    /**
     * 目标系统（windows / darwin / linux）
     */
    private String target;

    /**
     * 目标架构（x86_64 / aarch64）
     */
    private String arch;

    /**
     * SemVer 2.0 版本号
     */
    private String version;

    /**
     * 最低兼容 SemVer 2.0 版本号（可为空）
     */
    private String minSupportedVersion;

    /**
     * 安装包外部下载地址
     */
    private String downloadUrl;

    /**
     * Tauri Ed25519 minisign Base64 签名文本
     */
    private String signature;

    /**
     * 版本更新说明
     */
    private String releaseNotes;

    /**
     * 发布状态（0已发布 1草稿或下线）
     */
    private Integer status;

    /**
     * 最近发布时间
     */
    private LocalDateTime publishTime;

    /**
     * 内部备注
     */
    private String remark;

    /**
     * 创建人
     */
    private String createBy;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 更新人
     */
    private String updateBy;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
