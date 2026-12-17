package io.github.atengk.solid.ext.ai.enums;

/**
 * AI 知识库文档三模上传裁决策略枚举（纯内部枚举，严禁实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum AiUploadMode {

    /**
     * 自适应优先预签名直传（无 S3 时回退服务端代理分片）
     */
    AUTO,

    /**
     * 强制走服务端二进制分片代理
     */
    SERVER_PROXY
}
