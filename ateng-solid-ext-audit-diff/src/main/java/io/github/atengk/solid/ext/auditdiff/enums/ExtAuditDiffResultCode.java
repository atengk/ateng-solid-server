package io.github.atengk.solid.ext.auditdiff.enums;

import io.github.atengk.boot.core.code.IResultCode;
import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * {@code ext-audit-diff} 字段级变更审计扩展模块独占业务错误码枚举（专属号段：{@code 121001 ~ 121999}，
 * 禁止实现 {@code IBaseEnum} 以避免暴露至静态字典端点）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Getter
@AllArgsConstructor
public enum ExtAuditDiffResultCode implements IResultCode {

    /**
     * 变更审计记录不存在或不属于当前工作租户
     */
    AUDIT_DIFF_NOT_FOUND(121001, "变更审计记录不存在或无权访问"),

    /**
     * 查询起始时间晚于截止时间
     */
    AUDIT_DIFF_TIME_RANGE_INVALID(121002, "查询起始时间不能晚于截止时间"),

    /**
     * 分页筛选或业务类型查询参数不合法
     */
    AUDIT_DIFF_QUERY_INVALID(121003, "变更审计查询参数不合法"),

    /**
     * 传入的追踪标识为空、超长或包含非法字符
     */
    AUDIT_DIFF_TRACE_ID_INVALID(121004, "追踪标识格式不合法"),

    /**
     * 扩展运行期参数配置非法
     */
    AUDIT_DIFF_CONFIG_INVALID(121005, "变更审计扩展配置参数不合法"),

    /**
     * 变更明细 JSON 反序列化解析失败
     */
    AUDIT_DIFF_DESERIALIZE_FAILED(121006, "变更明细解析失败");

    /**
     * 6 位唯一业务状态码
     */
    private final Integer code;

    /**
     * 默认业务错误提示文案
     */
    private final String msg;
}
