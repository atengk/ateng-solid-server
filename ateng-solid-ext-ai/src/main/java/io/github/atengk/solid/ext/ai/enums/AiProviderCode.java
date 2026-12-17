package io.github.atengk.solid.ext.ai.enums;

/**
 * AI 模型上游供应协议标识枚举（纯内部枚举，严禁实现 {@code IBaseEnum}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public enum AiProviderCode {

    /**
     * OpenAI 兼容协议
     */
    OPENAI_COMPATIBLE,

    /**
     * DeepSeek 协议
     */
    DEEPSEEK,

    /**
     * 阿里云百炼 DashScope 协议
     */
    DASHSCOPE,

    /**
     * Ollama 本地推理协议
     */
    OLLAMA,

    /**
     * vLLM 推理网关协议
     */
    VLLM,

    /**
     * 离线 Mock 测试协议
     */
    MOCK
}
