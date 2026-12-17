package io.github.atengk.solid.common.spi.ai;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 企业同步 AI 对话结果契约（覆写 {@link #toString()} 严禁输出回答与思考链正文）。
 *
 * @param available        当前扩展服务是否启用可用
 * @param content          最终生成正文文本
 * @param reasoningContent 可选思考链推理文本
 * @param modelCode        实际命中的模型编码
 * @param promptTokens     输入消耗 Token 数
 * @param completionTokens 输出消耗 Token 数
 * @param totalTokens      总消耗 Token 数
 * @param citations        命中的 RAG 引用溯源列表（不可为 {@code null}）
 * @author Ateng
 * @since 2026-12-17
 */
public record AiChatResult(
        boolean available,
        String content,
        String reasoningContent,
        String modelCode,
        Integer promptTokens,
        Integer completionTokens,
        Integer totalTokens,
        List<AiCitation> citations
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 对引用列表执行不可变防御拷贝，确保无匹配时恒定返回空集合。
     */
    public AiChatResult {
        citations = citations == null || citations.isEmpty()
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(citations));
    }

    /**
     * 构造扩展未启用或被物理裁剪时的安全不可用返回体。
     *
     * @return 不可用态对话结果
     */
    public static AiChatResult unavailable() {
        return new AiChatResult(false, null, null, null, 0, 0, 0, Collections.emptyList());
    }

    @Override
    public String toString() {
        return "AiChatResult[available=" + available
                + ", contentLength=" + (content != null ? content.length() : 0)
                + ", reasoningLength=" + (reasoningContent != null ? reasoningContent.length() : 0)
                + ", modelCode=" + modelCode
                + ", promptTokens=" + promptTokens
                + ", completionTokens=" + completionTokens
                + ", totalTokens=" + totalTokens
                + ", citationCount=" + citations.size() + "]";
    }
}
