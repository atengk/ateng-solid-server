package io.github.atengk.solid.ext.workflow.api.result;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 轻量审批工作流（{@code ext-workflow}）专属业务错误码枚举（号段：{@code 120001 ~ 120029}）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Getter
@AllArgsConstructor
public enum ExtWorkflowResultCode implements IResultCode {

    /**
     * 审批工作流扩展未启用
     */
    WORKFLOW_NOT_ENABLED(120001, 404, "审批工作流扩展未启用"),

    /**
     * 工作流请求参数缺失、越界或格式不合法
     */
    WORKFLOW_PARAM_INVALID(120002, 400, "审批工作流请求参数不合法"),

    /**
     * 平台超管在跨租户观察态禁止执行个人发起、办理、抄送或草案附件上传
     */
    OBSERVATION_PERSONAL_ACTION_FORBIDDEN(120003, 403, "跨租户观察态禁止执行个人发起、审批办理、抄送或上传草稿附件"),

    /**
     * 当前用户非实例发起人、审批人、抄送人或授权监控管理员
     */
    WORKFLOW_INSTANCE_ACCESS_DENIED(120004, 403, "无权访问该审批流程实例"),

    /**
     * 流程定义节点数量或定义 JSON 总字节数超出上限
     */
    DEFINITION_LIMIT_EXCEEDED(120005, 400, "流程定义节点数量或 JSON 体积超出允许上限"),

    /**
     * 表单 Schema 包含白名单外控件、超深子表、非法字段标识、脚本规则或无效权限配置
     */
    FORM_SCHEMA_INVALID(120006, 400, "表单定义或字段权限配置不合法"),

    /**
     * 当前用户不在流程 START 节点允许的部门或角色发起范围内
     */
    WORKFLOW_STARTER_SCOPE_DENIED(120007, 403, "当前用户不在该流程允许的发起范围内"),

    /**
     * 发起人自选审批人超出节点预设候选范围或目标人员已停用离职
     */
    STARTER_SELECTED_ASSIGNEE_INVALID(120008, 400, "发起人自选审批人不在允许候选范围或目标用户不可用"),

    /**
     * 指定受派人、转办目标或抄送人在当前租户不存在或已停用/删除
     */
    ASSIGNEE_NOT_ACTIVE_IN_TENANT(120009, 400, "目标处理人或抄送人在当前租户不存在或已停用"),

    /**
     * 当前审批节点配置禁止执行驳回、退回（或目标超范围）、转办或抄送动作
     */
    NODE_ACTION_DISABLED(120010, 403, "当前节点禁止执行该审批动作或目标节点超出允许范围"),

    /**
     * 自动服务节点引用的 handlerKey 未在服务端白名单注册
     */
    SERVICE_HANDLER_NOT_REGISTERED(120011, 400, "自动服务节点处理器未在服务端白名单注册"),

    /**
     * 全局未开启 SpEL 条件求值时禁止发布含 spelExpression 的流程图
     */
    SPEL_CONDITION_FORBIDDEN(120012, 400, "全局未启用 SpEL 条件求值，禁止使用 SpEL 表达式连线"),

    /**
     * 管理员强制改派或强制终止必须填写原因说明
     */
    INTERVENE_REASON_REQUIRED(120013, 400, "强制改派或强制终止流程实例必须填写原因说明"),

    /**
     * 附件扩展名、大小、8KB 魔数校验未通过或上传票据已失效
     */
    ATTACHMENT_UPLOAD_INVALID(120014, 400, "审批附件格式、大小或文件头安全校验未通过"),

    /**
     * 表单提交的 fileId 非本人 DRAFT 附件或企图跨实例盗链嫁接
     */
    ATTACHMENT_OWNERSHIP_DENIED(120015, 403, "审批附件归属权校验失败或禁止跨实例复用"),

    /**
     * 无权下载附件或该附件所属字段在当前查看视角下为 HIDDEN
     */
    ATTACHMENT_ACCESS_DENIED(120016, 403, "无权下载该审批附件或所属字段当前不可见"),

    /**
     * 附件记录或底层存储对象不存在
     */
    ATTACHMENT_NOT_FOUND(120017, 404, "审批附件记录或底层文件不存在"),

    /**
     * SERVER_PROXY 分片序号或分片真实字节数与声明不符
     */
    ATTACHMENT_UPLOAD_PART_INVALID(120018, 400, "附件分片序号或真实字节长度与声明不一致"),

    /**
     * 底层对象存储读写或预签名签发异常
     */
    ATTACHMENT_STORAGE_ERROR(120019, 500, "审批附件对象存储读写或签名异常"),

    /**
     * 请求的预设示范模板标识不存在
     */
    PRESET_NOT_FOUND(120020, 404, "请求的流程预设模板不存在"),

    /**
     * 生产环境启用工作流缺少 Redis StringRedisTemplate
     */
    PROD_REDIS_REQUIRED(120021, 500, "生产环境启用工作流必须装配 StringRedisTemplate"),

    /**
     * 生产环境启用工作流严禁使用内存仓储模式
     */
    PROD_STORAGE_MODE_INVALID(120022, 500, "生产环境启用工作流严禁使用内存仓储模式"),

    /**
     * 汇报线选人解析深度超过允许上限
     */
    REPORT_LINE_DEPTH_EXCEEDED(120023, 400, "汇报线解析深度超过允许上限"),

    /**
     * 当前用户不是该待办任务的合法受派人
     */
    TASK_OPERATOR_NOT_MATCH(120024, 403, "当前操作人不是该待办任务的合法受派人"),

    /**
     * 附件上传会话存储不可用
     */
    UPLOAD_SESSION_UNAVAILABLE(120025, 503, "附件上传会话存储当前不可用"),

    /**
     * 快捷批量同意遇到当前节点存在生效必填表单字段的待办任务
     */
    WORKFLOW_BATCH_APPROVE_REQUIRED_FIELDS(120026, 400, "当前待办节点包含必填表单字段，请打开详情填写后审批"),

    /**
     * 单次快捷批量同意任务数量超过 20 条安全上限
     */
    WORKFLOW_BATCH_APPROVE_LIMIT_EXCEEDED(120027, 400, "单次快捷批量同意任务数量超出上限（最多 20 条）"),

    /**
     * 个人常用审批语不存在或无权操作他人短语
     */
    WORKFLOW_APPROVAL_PHRASE_NOT_FOUND(120028, 404, "常用审批语不存在或无权操作"),

    /**
     * 个人常用审批语数量超过 20 条上限
     */
    WORKFLOW_APPROVAL_PHRASE_LIMIT_EXCEEDED(120029, 400, "个人常用审批语数量已达上限（最多 20 条）");

    /**
     * 业务错误码（唯一号段：{@code 120001 ~ 120029}）
     */
    private final Integer code;

    /**
     * 对应 HTTP 语义状态码
     */
    private final int httpStatus;

    /**
     * 默认中文提示文案
     */
    private final String msg;
}
