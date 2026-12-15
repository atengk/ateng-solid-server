package io.github.atengk.solid.ext.workflow.handler;

import io.github.atengk.boot.workflow.core.ConditionTreeEvaluator;
import io.github.atengk.boot.workflow.spi.ServiceTaskContext;
import io.github.atengk.solid.ext.workflow.api.spi.SolidWorkflowServiceTaskHandler;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 内置零副作用 {@code SERVICE_TASK} 实用处理器：金额风控自动打标（{@code workflow_amount_risk_tag}）。
 * <p>
 * 读取节点属性 {@code amountField}（默认 {@code "amount"}）与 {@code threshold}（默认 {@code 5000}），
 * 使用 {@link BigDecimal} 进行精确数值比较后向流程控制变量 {@code variables} 写入
 * {@code riskLevel = "HIGH" | "NORMAL"} 与 {@code riskThreshold}，供排他条件网关分流。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class AmountRiskTagServiceTaskHandler implements SolidWorkflowServiceTaskHandler {

    /**
     * 处理器唯一白名单编码
     */
    public static final String HANDLER_KEY = "workflow_amount_risk_tag";

    private static final String DEFAULT_AMOUNT_FIELD = "amount";
    private static final BigDecimal DEFAULT_THRESHOLD = BigDecimal.valueOf(5000);

    @Override
    public String getHandlerKey() {
        return HANDLER_KEY;
    }

    @Override
    public String getDisplayName() {
        return "金额风控自动打标";
    }

    @Override
    public String getDescription() {
        return "按配置金额字段（默认 amount）与阈值（默认 5000）比较并输出 riskLevel（HIGH / NORMAL）与 riskThreshold 流程变量";
    }

    @Override
    public Map<String, Object> execute(ServiceTaskContext context) {
        Map<String, Object> nodeProps = context != null
                && context.getNode() != null
                && !CollectionUtils.isEmpty(context.getNode().getProperties())
                ? context.getNode().getProperties()
                : Map.of();

        String amountField = resolveAmountField(nodeProps.get("amountField"));
        BigDecimal threshold = parseBigDecimalOrDefault(nodeProps.get("threshold"), DEFAULT_THRESHOLD);

        Object rawAmount = context != null && !CollectionUtils.isEmpty(context.getFormData())
                ? ConditionTreeEvaluator.traverseMap(context.getFormData(), amountField)
                : null;
        BigDecimal actualAmount = parseBigDecimalOrDefault(rawAmount, BigDecimal.ZERO);

        String riskLevel = actualAmount.compareTo(threshold) >= 0 ? "HIGH" : "NORMAL";
        Map<String, Object> result = new LinkedHashMap<>(2);
        result.put("riskLevel", riskLevel);
        result.put("riskThreshold", threshold);
        return result;
    }

    private static String resolveAmountField(Object rawField) {
        if (rawField == null) {
            return DEFAULT_AMOUNT_FIELD;
        }
        String text = String.valueOf(rawField).trim();
        return StringUtils.hasText(text) ? text : DEFAULT_AMOUNT_FIELD;
    }

    private static BigDecimal parseBigDecimalOrDefault(Object rawValue, BigDecimal defaultVal) {
        if (rawValue == null) {
            return defaultVal;
        }
        if (rawValue instanceof BigDecimal bd) {
            return bd;
        }
        if (rawValue instanceof Number num) {
            if (num instanceof Double d && (d.isNaN() || d.isInfinite())) {
                return defaultVal;
            }
            if (num instanceof Float f && (f.isNaN() || f.isInfinite())) {
                return defaultVal;
            }
            return new BigDecimal(num.toString());
        }
        String text = String.valueOf(rawValue).trim();
        if (!StringUtils.hasText(text)) {
            return defaultVal;
        }
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException ex) {
            return defaultVal;
        }
    }
}
