package io.github.atengk.solid.ext.ai.session;

/**
 * 知识库文档三模上传会话原子状态枚举（严禁实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum AiUploadSessionStatus {

    /**
     * 初始化及分片上传进行中
     */
    INIT,

    /**
     * 已被一步原子消费锁定，禁止并发或重放二次提交
     */
    CONSUMING
}
