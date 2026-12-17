package io.github.atengk.solid.common.spi.ai;

import java.util.List;

/**
 * 面向核心域、工作流及二开业务扩展开放的纯 Java 企业 AI 服务口 SPI。
 * <p>
 * 保持纯 Java 零底座 AI/Milvus、零 Web 与零持久层依赖；在 {@code ext-ai} 未装配、停用或被物理裁剪时，
 * 默认由 {@link NoopSolidAiService} 安全退避兜底，避免上游业务强耦合扩展实现模块。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
public interface SolidAiService {

    /**
     * 指示当前运行时企业 AI 扩展服务是否已启用可用。
     *
     * @return {@code true} 表示可用，默认 {@code false}
     */
    default boolean isEnabled() {
        return false;
    }

    /**
     * 发起一次同步企业对话（内部完整执行可见性校验、双层配额预检/结算与脱敏审计）。
     *
     * @param command 同步对话指令
     * @return 对话结果；扩展不可用时返回 {@link AiChatResult#unavailable()}
     */
    AiChatResult chat(AiChatCommand command);

    /**
     * 按调用人权限交集在指定知识库中执行融合检索召回。
     *
     * @param command 知识库检索指令
     * @return 命中切片列表；扩展不可用或无匹配时保底返回空集合，严禁返回 {@code null}
     */
    List<AiKnowledgeHit> searchKnowledge(AiKnowledgeSearchCommand command);

    /**
     * 解析并渲染版本化提示词模板。
     *
     * @param command 提示词渲染指令
     * @return 渲染后的提示词文本；扩展不可用或未命中时返回 {@code null}
     */
    String renderPrompt(AiPromptRenderCommand command);
}
