package io.github.atengk.solid.ext.workflow.api.enums;

/**
 * 审批附件上传模式枚举。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public enum WorkflowAttachmentUploadMode {

    /**
     * 自适应裁决：S3 存储优先使用预签名单传或分片直传，本地存储自动降级为受控流分片代理
     */
    AUTO,

    /**
     * 强制经由服务端受控二进制流分片代理上传
     */
    SERVER_PROXY
}
