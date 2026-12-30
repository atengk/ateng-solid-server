package io.github.atengk.solid.ext.desktop.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseLogicEntity;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 平台全局桌面端版本发布持久层实体（映射物理表 {@code ext_desktop_release}，无 {@code tenant_id}）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Getter
@Setter
@NoArgsConstructor
@TableName("ext_desktop_release")
public class ExtDesktopRelease extends BaseLogicEntity {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 发布通道（stable / beta）
     */
    private String channel;

    /**
     * 目标操作系统（windows / darwin / linux）
     */
    private String target;

    /**
     * 目标 CPU 架构（x86_64 / aarch64）
     */
    private String arch;

    /**
     * SemVer 2.0 版本号（如 1.2.0）
     */
    private String version;

    /**
     * 可选最低兼容 SemVer 2.0 版本号（小于此版本触发强制更新）
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String minSupportedVersion;

    /**
     * 安装包外部安全下载地址（默认仅允许 https://）
     */
    private String downloadUrl;

    /**
     * Tauri Ed25519 minisign Base64 签名文本
     */
    private String signature;

    /**
     * 版本更新说明
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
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
     * 内部备注说明
     */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remark;
}
