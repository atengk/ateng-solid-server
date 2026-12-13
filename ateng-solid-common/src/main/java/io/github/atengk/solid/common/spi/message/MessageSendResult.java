package io.github.atengk.solid.common.spi.message;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;
import java.util.Objects;

/**
 * 批次消息发送返回结果（明细列表 {@code items} 永不返回 {@code null}）。
 *
 * @param batchId      发送批次追踪标识
 * @param status       批次汇总发送状态
 * @param totalCount   本批目标总数
 * @param successCount 成功目标数
 * @param failedCount  失败目标数
 * @param items        单目标投递结果明细列表（保底返回不可变空列表）
 * @author Ateng
 * @since 2026-12-13
 */
public record MessageSendResult(
        String batchId,
        MessageSendStatus status,
        int totalCount,
        int successCount,
        int failedCount,
        List<MessageSendItemResult> items
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public MessageSendResult {
        if (items == null || items.isEmpty()) {
            items = List.of();
        } else {
            items = items.stream()
                    .filter(Objects::nonNull)
                    .toList();
        }
    }
}
