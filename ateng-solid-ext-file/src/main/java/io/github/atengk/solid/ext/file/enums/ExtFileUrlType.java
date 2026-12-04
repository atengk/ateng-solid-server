package io.github.atengk.solid.ext.file.enums;

/**
 * 文件访问链接签发类型枚举。
 *
 * @author Ateng
 * @since 2026-12-04
 */
public enum ExtFileUrlType {

    /**
     * 永久公开直链（仅当文件为 PUBLIC、非本地存储且显式配置独立公开域名时返回）
     */
    PUBLIC_DIRECT,

    /**
     * 短效预签名临时访问链接
     */
    PRESIGNED
}
