package io.github.atengk.solid.ext.document.enums;

/**
 * 大 PDF 上传自适应裁决策略枚举（不实现 {@code IBaseEnum}，避免停用或裁剪时污染系统枚举目录）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum DocumentUploadMode {

    /**
     * 自动根据底层存储驱动裁决直传预签名或服务端分片代理
     */
    AUTO,

    /**
     * 强制走服务端二进制分片代理通道
     */
    SERVER_PROXY
}
