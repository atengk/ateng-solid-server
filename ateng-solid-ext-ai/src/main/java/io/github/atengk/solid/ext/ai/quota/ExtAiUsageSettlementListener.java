package io.github.atengk.solid.ext.ai.quota;

import io.github.atengk.boot.ai.quota.AiUsageSettlementEvent;
import io.github.atengk.boot.ai.quota.AiUsageSettlementListener;
import lombok.extern.slf4j.Slf4j;

/**
 * {@code ext-ai} 用量结算异步事件监听器：观测配额累加与流取消/断线场景下的估算结算状态。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
public class ExtAiUsageSettlementListener implements AiUsageSettlementListener {

    @Override
    public void onSettled(AiUsageSettlementEvent event) {
        if (event == null) {
            return;
        }
        if (log.isDebugEnabled()) {
            log.debug(
                    "AI 配额消费已记账: tenantId={}, userId={}, model={}, promptTokens={}, completionTokens={}, totalTokens={}, cancelled={}",
                    event.tenantId(),
                    event.userId(),
                    event.modelName(),
                    event.promptTokens(),
                    event.completionTokens(),
                    event.totalTokens(),
                    event.cancelled()
            );
        }
    }
}
