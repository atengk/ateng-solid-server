package io.github.atengk.solid.common.spi.ai;

import java.util.Collections;
import java.util.List;

/**
 * {@link SolidAiService} 的无害空操作兜底实现。
 * <p>
 * 当 {@code ateng-solid-ext-ai} 未装配、处于停用态或被脚手架物理裁剪时自动生效，
 * 确保业务模块调用静默安全降级且不抛出异常。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class NoopSolidAiService implements SolidAiService {

    @Override
    public boolean isEnabled() {
        return false;
    }

    @Override
    public AiChatResult chat(AiChatCommand command) {
        return AiChatResult.unavailable();
    }

    @Override
    public List<AiKnowledgeHit> searchKnowledge(AiKnowledgeSearchCommand command) {
        return Collections.emptyList();
    }

    @Override
    public String renderPrompt(AiPromptRenderCommand command) {
        return null;
    }
}
