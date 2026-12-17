package io.github.atengk.solid.ext.ai.enums;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * {@code ext-ai} AI 知识库与企业助手独占业务错误码枚举（号段：{@code 123000 ~ 123999}，实际使用 {@code 123001 ~ 123026}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@AllArgsConstructor
public enum ExtAiResultCode implements IResultCode {

    /**
     * AI 模型不存在或无权访问
     */
    AI_MODEL_NOT_FOUND(123001, "AI 模型不存在或无权访问"),

    /**
     * 当前未配置可用对话模型或模型已停用
     */
    AI_MODEL_UNAVAILABLE(123002, "当前未配置可用对话模型或模型已停用"),

    /**
     * 模型编码在当前租户下已存在
     */
    AI_MODEL_CODE_EXISTS(123003, "模型编码在当前租户下已存在"),

    /**
     * 模型服务地址不合法或未通过内网安全白名单校验
     */
    AI_MODEL_SSRF_BLOCKED(123004, "模型服务地址不合法或未通过内网安全白名单校验"),

    /**
     * 平台共享模型仅平台管理员可编辑或删除
     */
    AI_PLATFORM_MODEL_READONLY(123005, "平台共享模型仅平台管理员可编辑或删除"),

    /**
     * 该模型已被知识库、助手或配额规则引用，请先解绑后再删除
     */
    AI_MODEL_IN_USE(123006, "该模型已被知识库、助手或配额规则引用，请先解绑后再删除"),

    /**
     * 模型连通性探测失败，请检查密钥、地址或模型标识
     */
    AI_MODEL_TEST_FAILED(123007, "模型连通性探测失败，请检查密钥、地址或模型标识"),

    /**
     * 提示词版本不存在或无权访问
     */
    AI_PROMPT_NOT_FOUND(123008, "提示词版本不存在或无权访问"),

    /**
     * 平台共享提示词仅平台管理员可修改，请先克隆至本租户
     */
    AI_PLATFORM_PROMPT_READONLY(123009, "平台共享提示词仅平台管理员可修改，请先克隆至本租户"),

    /**
     * 该提示词已被启用助手引用，禁止删空全部版本
     */
    AI_PROMPT_IN_USE(123010, "该提示词已被启用助手引用，禁止删空全部版本"),

    /**
     * 知识库不存在或正在重建索引中，请稍后再试
     */
    AI_KB_NOT_FOUND_OR_REBUILDING(123011, "知识库不存在或正在重建索引中，请稍后再试"),

    /**
     * 知识库切片数超出当前轻量存储模式上限，请精简文档或启用 Milvus
     */
    AI_KB_CAPACITY_EXCEEDED(123012, "知识库切片数超出当前轻量存储模式上限，请精简文档或启用 Milvus"),

    /**
     * 当前知识库已存在相同内容的文档，请勿重复上传
     */
    AI_KB_DOC_DUPLICATE(123013, "当前知识库已存在相同内容的文档，请勿重复上传"),

    /**
     * 文档格式不受支持、魔数校验失败或超出 20MB 限制
     */
    AI_KB_DOC_FORMAT_INVALID(123014, "文档格式不受支持、魔数校验失败或超出 20MB 限制"),

    /**
     * 文档上传会话不存在、已过期或归属无效
     */
    AI_KB_UPLOAD_SESSION_INVALID(123015, "文档上传会话不存在、已过期或归属无效"),

    /**
     * 文档正在解析切片中，请勿并发删除或重复提交
     */
    AI_KB_DOC_INDEXING_CONFLICT(123016, "文档正在解析切片中，请勿并发删除或重复提交"),

    /**
     * 非私有可见的助手严禁绑定个人私有知识库
     */
    AI_ASSISTANT_PRIVATE_KB_FORBIDDEN(123017, "非私有可见的助手严禁绑定个人私有知识库"),

    /**
     * 系统内置通用助手不可删除或修改编码
     */
    AI_ASSISTANT_BUILTIN_PROTECTED(123018, "系统内置通用助手不可删除或修改编码"),

    /**
     * 无权访问他人个人对话会话或禁止跨租户观察态发起对话
     */
    AI_SESSION_FORBIDDEN(123019, "无权访问他人个人对话会话或禁止跨租户观察态发起对话"),

    /**
     * 流式会话不存在或无权中止该生成任务
     */
    AI_STREAM_CANCEL_FORBIDDEN(123020, "流式会话不存在或无权中止该生成任务"),

    /**
     * 当前租户 AI 调用次数已达上限，请明日再试或联系管理员调整
     */
    AI_QUOTA_TENANT_REQUEST_EXCEEDED(123021, "当前租户 AI 调用次数已达上限，请明日再试或联系管理员调整"),

    /**
     * 当前租户 AI Token 配额已耗尽，请明日再试或联系管理员调整
     */
    AI_QUOTA_TENANT_TOKEN_EXCEEDED(123022, "当前租户 AI Token 配额已耗尽，请明日再试或联系管理员调整"),

    /**
     * 您的个人 AI 调用次数已达今日或本月上限
     */
    AI_QUOTA_USER_REQUEST_EXCEEDED(123023, "您的个人 AI 调用次数已达今日或本月上限"),

    /**
     * 您的个人 AI Token 配额已达上限
     */
    AI_QUOTA_USER_TOKEN_EXCEEDED(123024, "您的个人 AI Token 配额已达上限"),

    /**
     * AI 请求过于频繁，请稍后重试
     */
    AI_RATE_LIMIT_EXCEEDED(123025, "AI 请求过于频繁，请稍后重试"),

    /**
     * 请求内容触发安全合规护栏拦截，已中止本次请求
     */
    AI_GUARDRAIL_BLOCKED(123026, "请求内容触发安全合规护栏拦截，已中止本次请求");

    /**
     * 业务错误码数值
     */
    private final Integer code;

    /**
     * 默认中文提示文案
     */
    private final String msg;
}
