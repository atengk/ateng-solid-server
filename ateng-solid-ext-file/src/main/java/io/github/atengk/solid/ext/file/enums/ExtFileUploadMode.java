package io.github.atengk.solid.ext.file.enums;

/**
 * 文件中心上传传输模式配置枚举。
 *
 * @author Ateng
 * @since 2026-12-04
 */
public enum ExtFileUploadMode {

    /**
     * 自动按底层存储驱动与文件大小裁决 S3 预签名直传或服务端分片代理
     */
    AUTO,

    /**
     * 强制经由服务端受鉴权二进制流分片接口中转上传（适用于内网隔离 S3 或本地磁盘）
     */
    SERVER_PROXY
}
