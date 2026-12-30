package io.github.atengk.solid.ext.document.enums;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * {@code ext-document} 文档模板套打与 PDF 治理独占业务错误码枚举（号段：{@code 124000 ~ 124999}，实际使用 {@code 124001 ~ 124025}）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Getter
@AllArgsConstructor
public enum ExtDocumentResultCode implements IResultCode {

    /**
     * 文档模板不存在或无权访问
     */
    DOC_TEMPLATE_NOT_FOUND(124001, "文档模板不存在或无权访问"),

    /**
     * 当前文档模板已停用
     */
    DOC_TEMPLATE_DISABLED(124002, "当前文档模板已停用"),

    /**
     * 模板编码在当前租户下已存在
     */
    DOC_TEMPLATE_CODE_EXISTS(124003, "模板编码在当前租户下已存在"),

    /**
     * 模板文件格式不合法、超过体积限制或存在压缩炸弹风险
     */
    DOC_TEMPLATE_FILE_INVALID(124004, "模板文件格式不合法、超过体积限制或存在压缩炸弹风险"),

    /**
     * 模板变量配置或印章引用不合法
     */
    DOC_TEMPLATE_SCHEMA_INVALID(124005, "模板变量配置或印章引用不合法"),

    /**
     * 平台共享模板仅平台管理员可编辑或删除，请先克隆至本租户
     */
    DOC_PLATFORM_TEMPLATE_READONLY(124006, "平台共享模板仅平台管理员可编辑或删除，请先克隆至本租户"),

    /**
     * 视觉印章不存在
     */
    DOC_SEAL_NOT_FOUND(124007, "视觉印章不存在"),

    /**
     * 当前视觉印章已停用
     */
    DOC_SEAL_DISABLED(124008, "当前视觉印章已停用"),

    /**
     * 印章编码在当前作用域下已存在
     */
    DOC_SEAL_CODE_EXISTS(124009, "印章编码在当前作用域下已存在"),

    /**
     * 无权访问或使用他人个人视觉印章
     */
    DOC_SEAL_FORBIDDEN(124010, "无权访问或使用他人个人视觉印章"),

    /**
     * 视觉印章图片仅支持 2MB 以内的 PNG 或 WEBP 格式
     */
    DOC_SEAL_FILE_INVALID(124011, "视觉印章图片仅支持 2MB 以内的 PNG 或 WEBP 格式"),

    /**
     * PDF 上传会话不存在、已过期或归属无效
     */
    DOC_UPLOAD_SESSION_INVALID(124012, "PDF 上传会话不存在、已过期或归属无效"),

    /**
     * 输入文件非合法 PDF 文档或超出 20MB 大小限制
     */
    DOC_PDF_FILE_INVALID(124013, "输入文件非合法 PDF 文档或超出 20MB 大小限制"),

    /**
     * PDF 页数超出单次处理上限（50 页）
     */
    DOC_PDF_PAGE_LIMIT_EXCEEDED(124014, "PDF 页数超出单次处理上限（50 页）"),

    /**
     * PDF 源文档口令缺失或校验失败
     */
    DOC_PDF_PASSWORD_INCORRECT(124015, "PDF 源文档口令缺失或校验失败"),

    /**
     * 未在 PDF 中检索到目标盖章或涂黑关键字
     */
    DOC_PDF_KEYWORD_NOT_FOUND(124016, "未在 PDF 中检索到目标盖章或涂黑关键字"),

    /**
     * 当前未启用外置文档转换服务（Gotenberg）或转换失败
     */
    DOC_PDF_CONVERT_UNAVAILABLE(124017, "当前未启用外置文档转换服务（Gotenberg）或转换失败"),

    /**
     * 批量套打份数超出当前模式允许上限
     */
    DOC_BATCH_COUNT_EXCEEDED(124018, "批量套打份数超出当前模式允许上限"),

    /**
     * 异步批量套打模式禁止传递 PDF 加密口令
     */
    DOC_ASYNC_BATCH_PASSWORD_FORBIDDEN(124019, "异步批量套打模式禁止传递 PDF 加密口令"),

    /**
     * 文档处理记录不存在或无权访问
     */
    DOC_RECORD_NOT_FOUND(124020, "文档处理记录不存在或无权访问"),

    /**
     * 该文档产物已过期并被系统清理
     */
    DOC_RECORD_ARTIFACT_CLEANED(124021, "该文档产物已过期并被系统清理"),

    /**
     * 缺少永久归档授权，无法指定 PERMANENT 保留策略
     */
    DOC_PERMANENT_ARCHIVE_FORBIDDEN(124022, "缺少永久归档授权，无法指定 PERMANENT 保留策略"),

    /**
     * 模板打印预设配置格式或参数范围不合法
     */
    DOC_PRINT_PRESET_INVALID(124023, "模板打印预设配置格式或参数范围不合法"),

    /**
     * 本次打印份数将超出模板设定的最大打印次数上限
     */
    DOC_PRINT_LIMIT_EXCEEDED(124024, "本次打印份数将超出模板设定的最大打印次数上限"),

    /**
     * 打印防重审计回执参数不合法
     */
    DOC_PRINT_AUDIT_INVALID(124025, "打印防重审计回执参数不合法");

    /**
     * 业务错误码数值
     */
    private final Integer code;

    /**
     * 默认中文提示文案
     */
    private final String msg;
}
