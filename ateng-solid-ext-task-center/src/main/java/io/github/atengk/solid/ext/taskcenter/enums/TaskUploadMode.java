package io.github.atengk.solid.ext.taskcenter.enums;

/**
 * 异步任务导入源文件上传模式配置枚举（不实现 {@code IBaseEnum}，避免污染纯内核枚举暴露清单）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public enum TaskUploadMode {

    /**
     * 自动适配：S3 驱动下按阈值自动裁决单直传或分片直传，Local 驱动下自动降级服务端分片代理
     */
    AUTO,

    /**
     * 强制走服务端流式代理上传
     */
    SERVER_PROXY
}
