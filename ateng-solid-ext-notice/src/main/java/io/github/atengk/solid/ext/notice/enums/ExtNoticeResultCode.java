package io.github.atengk.solid.ext.notice.enums;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 通知公告与站内信扩展模块业务错误码枚举（专属分段：111001 ~ 111011）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Getter
@AllArgsConstructor
public enum ExtNoticeResultCode implements IResultCode {

    /**
     * 通知记录不存在或不属于当前工作租户
     */
    NOTICE_NOT_FOUND(111001, "通知记录不存在"),

    /**
     * 当前通知生命周期状态不允许执行目标流转动作（如编辑已发布、撤回非已发布、取消非定时记录等）
     */
    NOTICE_STATUS_NOT_ALLOWED(111002, "当前通知状态不允许执行该操作"),

    /**
     * 仅草稿或已撤回状态的通知允许逻辑删除
     */
    NOTICE_DELETE_STATUS_FORBIDDEN(111003, "仅草稿或已撤回状态的通知允许删除"),

    /**
     * 单次批量删除通知数量超出安全上限
     */
    NOTICE_DELETE_BATCH_TOO_LARGE(111004, "单次批量删除通知数量超出上限"),

    /**
     * 业务跳转路径不合法（仅允许单斜杠开头的合法站内相对路由及可选安全字符白名单查询串）
     */
    NOTICE_BIZ_URL_INVALID(111005, "跳转路径仅允许以单斜杠开头的合法站内相对路由"),

    /**
     * 非全员投递类型未提供有效目标主键集合
     */
    NOTICE_TARGET_REQUIRED(111006, "非全员投递时必须指定至少一个有效投递目标"),

    /**
     * 定向投递解析出的正常在职接收人数超出系统配置上限
     */
    NOTICE_TARGET_USERS_EXCEEDED(111007, "目标接收人数超出单次发送上限"),

    /**
     * 提交定时发布缺少合法未来发布时间
     */
    NOTICE_SCHEDULE_TIME_REQUIRED(111008, "定时发布时间不能为空且必须晚于当前时间"),

    /**
     * 实时通道未启用、主开关关闭或存在越权/非法身份覆盖请求
     */
    NOTICE_REALTIME_FORBIDDEN(111009, "通知实时通道未启用或无权访问"),

    /**
     * 收件箱增量同步游标或条数参数不合法（如缺失 sincePublishTime 却单传 afterNoticeId）
     */
    NOTICE_SYNC_CURSOR_INVALID(111010, "通知增量同步游标参数不合法"),

    /**
     * 跨端免打扰偏好配置参数不合法（非法 HH:mm 时段或未知静音通知分类）
     */
    NOTICE_PREFERENCE_INVALID(111011, "通知免打扰偏好参数不合法");

    /**
     * 6 位唯一业务状态码
     */
    private final Integer code;

    /**
     * 默认业务错误提示
     */
    private final String msg;
}
