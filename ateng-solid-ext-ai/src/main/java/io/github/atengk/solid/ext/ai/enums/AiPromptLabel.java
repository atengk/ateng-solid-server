package io.github.atengk.solid.ext.ai.enums;

/**
 * 版本化提示词生命周期标签枚举（纯内部枚举，严禁实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum AiPromptLabel {

    /**
     * 草稿版本（支持编辑正文与物理删除）
     */
    DRAFT,

    /**
     * 灰度版本
     */
    CANARY,

    /**
     * 生效生产版本（同编码至多一行）
     */
    PROD
}
