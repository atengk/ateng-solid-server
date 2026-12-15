package io.github.atengk.solid.ext.taskcenter.enums;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * {@code ext-task-center} 异步任务中心扩展模块业务错误码枚举（专属分段：{@code 119001 ~ 119018}）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Getter
@AllArgsConstructor
public enum ExtTaskCenterResultCode implements IResultCode {

    /**
     * 任务记录不存在，或不属于当前工作租户 / 当前操作人
     */
    TASK_NOT_FOUND(119001, "异步任务不存在或无权访问"),

    /**
     * 提交或初始化上传时传入未注册的任务编码
     */
    TASK_CODE_UNSUPPORTED(119002, "不支持的异步任务编码"),

    /**
     * 当前用户缺少目标任务处理器声明的业务权限
     */
    TASK_PERMISSION_DENIED(119003, "缺少执行该异步任务所需的业务权限"),

    /**
     * 任务业务参数非法、缺失必填源文件、数据行为 0 或超出上限
     */
    TASK_PARAMS_INVALID(119004, "异步任务参数或源文件要求不合法"),

    /**
     * 当前用户在当前工作租户下的未决任务数已达上限
     */
    TASK_USER_CONCURRENCY_EXCEEDED(119005, "当前用户活跃异步任务数已达上限，请稍后再试"),

    /**
     * 当前工作租户下的全局活跃任务数已达上限
     */
    TASK_TENANT_CONCURRENCY_EXCEEDED(119006, "当前租户活跃异步任务数已达上限，请稍后再试"),

    /**
     * 任务当前已处于终态或不可变更状态，拒绝取消或状态转换
     */
    TASK_STATUS_CONFLICT(119007, "当前任务状态不允许该操作"),

    /**
     * 该任务类型不允许重跑或当前尚未达到终态
     */
    TASK_RERUN_FORBIDDEN(119008, "当前任务不允许重跑"),

    /**
     * 任务未产出或无可供下载的产物文件
     */
    TASK_ARTIFACT_NOT_READY(119009, "任务暂无可下载的产物文件"),

    /**
     * 任务产物已超过保留期并被物理清理
     */
    TASK_ARTIFACT_EXPIRED(119010, "任务产物已过期并被清理"),

    /**
     * 上传会话令牌无效、已过期、与当前用户/租户或任务编码不匹配
     */
    TASK_UPLOAD_SESSION_NOT_FOUND(119011, "上传会话无效、已过期或任务上下文不匹配"),

    /**
     * 上传会话正在被消费或已完成/已中止，禁止重复提交或续传
     */
    TASK_UPLOAD_SESSION_CONFLICT(119012, "上传会话已被消费或已中止"),

    /**
     * 源文件扩展名不在白名单或文件头 8KB 魔数嗅探校验未通过
     */
    TASK_UPLOAD_FILE_TYPE_INVALID(119013, "不支持的源文件类型或文件内容校验未通过"),

    /**
     * 上传源文件声明或实际落盘字节数超过允许上限
     */
    TASK_UPLOAD_FILE_TOO_LARGE(119014, "上传源文件大小超出允许上限"),

    /**
     * 分片序号越界、Content-Length 缺失或真实流长度与声明分片大小不匹配
     */
    TASK_UPLOAD_PART_INVALID(119015, "上传分片编号或分片字节长度不合法"),

    /**
     * 多分片合并失败或存储对象落盘真实字节核对不一致
     */
    TASK_UPLOAD_STORAGE_VERIFY_FAILED(119016, "上传文件合并或落盘核验失败"),

    /**
     * 分布式上传会话 Redis 存储异常触发 Fail-Closed 熔断
     */
    TASK_UPLOAD_SESSION_STORE_UNAVAILABLE(119017, "分布式上传会话存储服务暂不可用"),

    /**
     * 异步开跑前实时复核未通过（工作租户停用过期、提交人离职停用或业务权限已被回收）
     */
    TASK_EXECUTION_SECURITY_REJECTED(119018, "异步任务开跑安全复核未通过");

    /**
     * 6 位唯一业务状态码
     */
    private final Integer code;

    /**
     * 默认业务错误提示
     */
    private final String msg;
}
