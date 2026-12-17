package io.github.atengk.solid.common.spi.ai;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 版本化提示词模板渲染指令（覆写 {@link #toString()} 严禁输出渲染变量明文值）。
 *
 * @param tenantId   归属工作租户主键，不可为空
 * @param promptCode 提示词编码（本租户优先，平台共享版本兜底）
 * @param label      目标版本标签（如 {@code PROD}、{@code CANARY}，为空默认取 {@code PROD}）
 * @param variables  模板变量映射
 * @author Ateng
 * @since 2026-12-17
 */
public record AiPromptRenderCommand(
        Long tenantId,
        String promptCode,
        String label,
        Map<String, Object> variables
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 对模板变量映射执行不可变防御拷贝。
     */
    public AiPromptRenderCommand {
        variables = variables == null || variables.isEmpty()
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(variables));
    }

    @Override
    public String toString() {
        return "AiPromptRenderCommand[tenantId=" + tenantId
                + ", promptCode=" + promptCode
                + ", label=" + label
                + ", variableCount=" + variables.size() + "]";
    }
}
