package io.github.atengk.solid.ext.file.enums;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 文件与附件管理扩展业务错误码枚举（专属分段：110000 ~ 110999）。
 *
 * @author Ateng
 * @since 2026-12-04
 */
@Getter
@AllArgsConstructor
public enum ExtFileResultCode implements IResultCode {

    /**
     * 文件记录不存在或不属于当前工作租户
     */
    FILE_NOT_FOUND(110001, "文件不存在或无权访问"),

    /**
     * 扩展名不在允许白名单、命中高危禁止黑名单或魔数嗅探不匹配
     */
    FILE_TYPE_NOT_ALLOWED(110002, "不支持的文件类型或存在安全风险，已拒绝"),

    /**
     * 文件大小为 0、超出配置上限或与声明大小不符
     */
    FILE_SIZE_INVALID(110003, "文件大小不合法或超出允许限制"),

    /**
     * 上传会话令牌不存在、已过期、已完成或与当前工作租户/操作人不匹配
     */
    UPLOAD_SESSION_INVALID(110004, "上传会话无效、已过期或租户上下文已变更"),

    /**
     * 代理或直传分片号越界或分片字节长度与声明不一致
     */
    UPLOAD_PART_INVALID(110005, "上传分片编号或分片大小不合法"),

    /**
     * 上传确认阶段合并或落盘核验失败
     */
    UPLOAD_CONFIRM_FAILED(110006, "文件上传确认失败"),

    /**
     * 文件类型或体积不符合在线纯文本预览要求
     */
    FILE_PREVIEW_NOT_SUPPORTED(110007, "当前文件类型或体积不支持在线纯文本预览"),

    /**
     * 对象存储服务或分布式上传会话基础设施不可用
     */
    FILE_STORAGE_UNAVAILABLE(110008, "文件存储或上传会话服务暂不可用"),

    /**
     * 单次批量删除文件数量超出系统上限
     */
    FILE_BATCH_DELETE_EXCEEDED(110009, "单次批量删除文件数量超出允许上限"),

    /**
     * 外链分享记录不存在或已失效
     */
    FILE_SHARE_NOT_FOUND(110010, "外链分享不存在或已失效"),

    /**
     * 外链分享已过期或已撤销
     */
    FILE_SHARE_EXPIRED_OR_REVOKED(110011, "外链分享已过期或已撤销"),

    /**
     * 外链分享已达到最大下载次数上限
     */
    FILE_SHARE_DOWNLOAD_LIMIT_EXCEEDED(110012, "外链分享已达到最大下载次数上限"),

    /**
     * 外链分享提取码校验未通过
     */
    FILE_SHARE_EXTRACT_CODE_INVALID(110013, "提取码不正确"),

    /**
     * 外链分享提取码连续输错触发防爆破临时锁定
     */
    FILE_SHARE_LOCKED(110014, "提取码连续错误次数过多，请稍后再试"),

    /**
     * 外链分享参数（有效期、提取码或下载上限）不合法
     */
    FILE_SHARE_INVALID_PARAMS(110015, "外链分享参数配置不合法"),

    /**
     * 个人空间越权操作非本人或非个人快传域文件
     */
    FILE_PERSONAL_SCOPE_FORBIDDEN(110016, "个人空间仅允许操作本人上传的个人快传文件");

    /**
     * 业务错误码
     */
    private final Integer code;

    /**
     * 默认错误提示文案
     */
    private final String msg;
}
