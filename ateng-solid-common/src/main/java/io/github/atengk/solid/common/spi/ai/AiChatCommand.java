package io.github.atengk.solid.common.spi.ai;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 面向核心域与行业扩展开放的企业同步 AI 对话指令（覆写 {@link #toString()} 严禁输出提示词与提问明文）。
 *
 * @param tenantId         归属工作租户主键，不可为空
 * @param operatorUserId   发起调用的操作人用户主键，不可为空
 * @param operatorUsername 发起调用的操作人账号快照
 * @param assistantCode    目标企业助手编码（优先按助手聚合配置执行对话与知识检索）
 * @param modelCode        目标 AI 模型编码（未指定助手编码时按租户私有模型优先策略解析）
 * @param promptCode       可选版本化提示词编码
 * @param promptVariables  提示词模板渲染变量映射
 * @param systemPrompt     可选显式系统提示词覆盖文本
 * @param userMessage      用户提问正文
 * @param kbCodes          可选额外指定的知识库编码列表（执行调用人可见性交集校验）
 * @param temperature      可选采样温度覆盖值
 * @param maxOutputTokens  可选最大输出 Token 上限覆盖值
 * @author Ateng
 * @since 2026-12-17
 */
public record AiChatCommand(
        Long tenantId,
        Long operatorUserId,
        String operatorUsername,
        String assistantCode,
        String modelCode,
        String promptCode,
        Map<String, Object> promptVariables,
        String systemPrompt,
        String userMessage,
        List<String> kbCodes,
        Double temperature,
        Integer maxOutputTokens
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 对集合参数执行不可变防御拷贝，防止空指针与外部可变集合污染。
     */
    public AiChatCommand {
        promptVariables = promptVariables == null || promptVariables.isEmpty()
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(promptVariables));
        kbCodes = kbCodes == null || kbCodes.isEmpty()
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(kbCodes));
    }

    @Override
    public String toString() {
        return "AiChatCommand[tenantId=" + tenantId
                + ", operatorUserId=" + operatorUserId
                + ", operatorUsername=" + operatorUsername
                + ", assistantCode=" + assistantCode
                + ", modelCode=" + modelCode
                + ", promptCode=" + promptCode
                + ", promptVariableCount=" + promptVariables.size()
                + ", systemPromptLength=" + (systemPrompt != null ? systemPrompt.length() : 0)
                + ", userMessageLength=" + (userMessage != null ? userMessage.length() : 0)
                + ", kbCodeCount=" + kbCodes.size()
                + ", temperature=" + temperature
                + ", maxOutputTokens=" + maxOutputTokens + "]";
    }
}
