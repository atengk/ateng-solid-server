package io.github.atengk.solid.ext.job.local.enums;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 轻量定时任务扩展模块业务错误码枚举（专属分段：114001 ~ 114012）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
@Getter
@AllArgsConstructor
public enum ExtJobLocalResultCode implements IResultCode {

    /**
     * 定时任务记录不存在
     */
    JOB_NOT_FOUND(114001, "定时任务不存在"),

    /**
     * 任务唯一名称已被占用
     */
    JOB_NAME_EXISTS(114002, "任务名称已存在"),

    /**
     * 指定的白名单处理器编码未注册或已下线
     */
    JOB_HANDLER_NOT_FOUND(114003, "白名单任务处理器不存在或已下线"),

    /**
     * Cron 表达式或固定周期配置非法
     */
    JOB_TRIGGER_INVALID(114004, "Cron 表达式或调度周期参数不合法"),

    /**
     * 默认参数或手动触发参数非合法 JSON 对象或超出长度上限
     */
    JOB_PARAMS_INVALID(114005, "任务参数必须为合法 JSON 对象且不超过大小上限"),

    /**
     * 仍在调度引擎正常注册的静态注解任务禁止删除
     */
    JOB_STATIC_DELETE_FORBIDDEN(114006, "仍在运行的静态注解任务不允许删除"),

    /**
     * 静态注解任务尝试修改策略、处理器、参数等受保护字段
     */
    JOB_STATIC_FIELD_READONLY(114007, "静态注解任务仅允许修改触发规则、启停状态与描述"),

    /**
     * 任务处于孤儿未注册态或处理器缺失态，不支持启停、改规则或手动触发
     */
    JOB_RUNTIME_UNAVAILABLE(114008, "任务未在调度引擎注册或处理器缺失，当前仅支持只读或清理"),

    /**
     * 手动异步触发有界队列已满
     */
    JOB_TRIGGER_QUEUE_FULL(114009, "手动触发队列繁忙，请稍后再试"),

    /**
     * 多租户 PARAM 模式下目标租户不存在或不可用
     */
    JOB_TARGET_TENANT_INVALID(114010, "目标租户不存在或不可用"),

    /**
     * 任务执行日志记录不存在
     */
    JOB_LOG_NOT_FOUND(114011, "任务执行日志不存在"),

    /**
     * 任务创建后尝试变更不可变的 jobName
     */
    JOB_NAME_IMMUTABLE(114012, "任务名称创建后不允许修改");

    /**
     * 6 位唯一业务状态码
     */
    private final Integer code;

    /**
     * 默认业务错误提示
     */
    private final String msg;
}
