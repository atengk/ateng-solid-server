package io.github.atengk.solid.ext.desktop.vo;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * Tauri v2 {@code tauri-plugin-updater} 动态更新端点原生裸 JSON 载荷模型（严禁包裹 {@code Result<T>}）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TauriUpdaterManifestVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 新版本 SemVer 2.0 字符串（如 {@code 1.2.0}）
     */
    private String version;

    /**
     * 更新日志说明（无说明时返回空字符串）
     */
    private String notes;

    /**
     * RFC 3339 UTC 发布时间戳（如 {@code 2026-12-30T12:00:00Z}）
     */
    @JsonProperty("pub_date")
    private String pubDate;

    /**
     * 安装包安全下载地址
     */
    private String url;

    /**
     * Tauri Ed25519 minisign Base64 签名文本
     */
    private String signature;
}
