package io.github.atengk.solid.system.api.command;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 操作审计记录持久化指令，用于跨模块统一归集并幂等落库 {@code sys_oper_log}。
 *
 * @author Ateng
 * @since 2026-11-29
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OperateAuditCommand implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 事件全局唯一幂等标识（UUID 字符串）
     */
    private String eventId;

    /**
     * 全链路追踪标识
     */
    private String traceId;

    /**
     * 生效租户主键（无法解析时由服务端兜底平台租户 {@code 0L}）
     */
    private Long tenantId;

    /**
     * 操作人用户主键（可为空）
     */
    private Long userId;

    /**
     * 上下文兜底操作人名（服务端优先按主键回查真实账号）
     */
    private String userName;

    /**
     * 功能模块名称
     */
    private String module;

    /**
     * 操作类型编码（对齐 {@code OperateTypeEnum.getCode()}，缺省时由服务端回落 {@code OTHER}）
     */
    private Integer operateType;

    /**
     * 操作语义描述
     */
    private String description;

    /**
     * HTTP 请求方法
     */
    private String requestMethod;

    /**
     * 请求 URL 或路由模板
     */
    private String requestUrl;

    /**
     * 客户端来源 IP
     */
    private String clientIp;

    /**
     * 操作归属地
     */
    private String operateLocation;

    /**
     * 解析后的浏览器名称与版本
     */
    private String browser;

    /**
     * 解析后的操作系统名称与版本
     */
    private String os;

    /**
     * 已脱敏请求参数字符串
     */
    private String requestParams;

    /**
     * 已脱敏响应摘要字符串
     */
    private String responseResult;

    /**
     * 执行状态（{@code 0}=成功，{@code 1}=失败，对齐 {@code LogStatusEnum}）
     */
    private Integer status;

    /**
     * 执行耗时（毫秒）
     */
    private Long costTime;

    /**
     * 原始或摘要异常信息（落库前服务端执行 SQL 与堆栈脱敏）
     */
    private String errorMsg;

    /**
     * 扩展属性 JSON 字符串（可为空）
     */
    private String extraJson;

    /**
     * 操作发生时间
     */
    private LocalDateTime operateTime;
}
