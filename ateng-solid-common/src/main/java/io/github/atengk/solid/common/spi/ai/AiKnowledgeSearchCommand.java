package io.github.atengk.solid.common.spi.ai;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 知识库多库融合召回检索指令（自动执行调用人可见性交集防御，覆写 {@link #toString()} 隐藏检索问题原文）。
 *
 * @param tenantId        归属工作租户主键，不可为空
 * @param operatorUserId  当前发起检索的操作人用户主键，不可为空
 * @param kbCodes         目标知识库编码列表
 * @param query           用户检索问题文本
 * @param topK            期望返回的最大命中条数
 * @param minScore        最低相关性得分阈值
 * @param rerankModelCode 可选重排模型编码
 * @author Ateng
 * @since 2026-12-17
 */
public record AiKnowledgeSearchCommand(
        Long tenantId,
        Long operatorUserId,
        List<String> kbCodes,
        String query,
        Integer topK,
        Double minScore,
        String rerankModelCode
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 对知识库编码集合执行不可变防御拷贝。
     */
    public AiKnowledgeSearchCommand {
        kbCodes = kbCodes == null || kbCodes.isEmpty()
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(kbCodes));
    }

    @Override
    public String toString() {
        return "AiKnowledgeSearchCommand[tenantId=" + tenantId
                + ", operatorUserId=" + operatorUserId
                + ", kbCodeCount=" + kbCodes.size()
                + ", queryLength=" + (query != null ? query.length() : 0)
                + ", topK=" + topK
                + ", minScore=" + minScore
                + ", rerankModelCode=" + rerankModelCode + "]";
    }
}
