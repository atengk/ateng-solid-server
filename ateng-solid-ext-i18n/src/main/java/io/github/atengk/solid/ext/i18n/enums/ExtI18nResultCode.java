package io.github.atengk.solid.ext.i18n.enums;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * {@code ext-i18n} 企业动态多语言国际化治理独占业务错误码枚举（号段：{@code 125000 ~ 125999}，实际使用 {@code 125001 ~ 125016}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@AllArgsConstructor
public enum ExtI18nResultCode implements IResultCode {

    /**
     * 目标语种不存在
     */
    LANGUAGE_NOT_FOUND(125001, "目标语种不存在"),

    /**
     * 语种标签格式不合法，须符合 BCP-47 规范
     */
    INVALID_LOCALE_CODE(125002, "语种标签格式不合法，须符合 BCP-47 规范（如 zh-CN、en-US）"),

    /**
     * 语种标签已存在
     */
    LANGUAGE_ALREADY_EXISTS(125003, "语种标签已存在"),

    /**
     * 默认语种受保护，禁止停用或删除
     */
    DEFAULT_LANGUAGE_PROTECTED(125004, "默认语种受保护，禁止停用或删除"),

    /**
     * 已停用语种不可设为默认语种
     */
    DISABLED_LANGUAGE_CANNOT_BE_DEFAULT(125005, "已停用语种不可设为默认语种"),

    /**
     * 该语种下仍存在词条记录，禁止删除
     */
    LANGUAGE_IN_USE(125006, "该语种下仍存在词条记录，禁止删除（请先停用或清理词条）"),

    /**
     * 仅平台默认租户（非观察态）可维护语种配置
     */
    PLATFORM_LANGUAGE_ONLY(125007, "仅平台默认租户（非观察态）可维护语种配置"),

    /**
     * 目标词条不存在
     */
    MESSAGE_NOT_FOUND(125008, "目标词条不存在"),

    /**
     * 词条键名格式不合法或包含禁止的原型污染段
     */
    INVALID_MESSAGE_KEY(125009, "词条键名格式不合法或包含禁止的原型污染段"),

    /**
     * 词条键名前缀与所属分类不匹配
     */
    CATEGORY_PREFIX_MISMATCH(125010, "词条键名前缀与所属分类不匹配"),

    /**
     * 当前语种与作用域下已存在相同词条键名
     */
    MESSAGE_ALREADY_EXISTS(125011, "当前语种与作用域下已存在相同词条键名"),

    /**
     * 普通租户或跨租户观察态禁止修改或删除平台基线词条
     */
    PLATFORM_MESSAGE_PROTECTED(125012, "普通租户或跨租户观察态禁止修改或删除平台基线词条"),

    /**
     * 目标语种未启用，无法执行词条导入或发布
     */
    LANGUAGE_DISABLED(125013, "目标语种未启用，无法执行词条导入或发布"),

    /**
     * 导入文件大小、嵌套深度或条数超出安全上限
     */
    IMPORT_LIMIT_EXCEEDED(125014, "导入文件大小、嵌套深度或条数超出安全上限"),

    /**
     * 导入 JSON 或 Excel 格式非法、存在非文本值或校验未通过
     */
    INVALID_IMPORT_PAYLOAD(125015, "导入 JSON 或 Excel 格式非法、存在非文本值或校验未通过"),

    /**
     * 系统至少须保留一个启用态语种
     */
    LAST_ENABLED_LANGUAGE_PROTECTED(125016, "系统至少须保留一个启用态语种");

    /**
     * 业务错误码数值
     */
    private final Integer code;

    /**
     * 默认中文提示文案
     */
    private final String msg;
}
