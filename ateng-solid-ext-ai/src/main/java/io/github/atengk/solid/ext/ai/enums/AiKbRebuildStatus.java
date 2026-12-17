package io.github.atengk.solid.ext.ai.enums;

/**
 * 知识库索引版本异步重建状态枚举（纯内部枚举，严禁实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum AiKbRebuildStatus {

    /**
     * 空闲就绪态
     */
    IDLE,

    /**
     * 正在写入下一索引版本（期间旧版本可检，写操作锁定）
     */
    REBUILDING,

    /**
     * 最近一次异步重建失败（线上仍保留旧激活版本可检）
     */
    FAILED
}
