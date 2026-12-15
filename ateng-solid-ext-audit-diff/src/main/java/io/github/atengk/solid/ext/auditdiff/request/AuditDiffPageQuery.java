package io.github.atengk.solid.ext.auditdiff.request;

import io.github.atengk.boot.core.model.PageQuery;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.format.annotation.DateTimeFormat;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 字段级变更审计只读分页检索查询参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class AuditDiffPageQuery extends PageQuery {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 业务对象类型编码（精确匹配）
     */
    @Size(max = 64, message = "业务类型编码长度不能超过 64 个字符")
    private String bizType;

    /**
     * 业务主键字符串（精确匹配）
     */
    @Size(max = 64, message = "业务主键长度不能超过 64 个字符")
    private String bizId;

    /**
     * 操作类型编码（对齐 {@code OperateTypeEnum.code}）
     */
    private Integer operateType;

    /**
     * 全链路追踪标识（精确匹配）
     */
    @Size(max = 64, message = "追踪标识长度不能超过 64 个字符")
    private String traceId;

    /**
     * 操作人账号或昵称（包含模糊匹配）
     */
    @Size(max = 64, message = "操作人关键字长度不能超过 64 个字符")
    private String operatorUserName;

    /**
     * 综合关键字（匹配 {@code biz_label} 或 {@code change_summary}）
     */
    @Size(max = 128, message = "综合关键字长度不能超过 128 个字符")
    private String keyword;

    /**
     * 变更发生时间起始边界（含）
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime beginTime;

    /**
     * 变更发生时间截止边界（含）
     */
    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private LocalDateTime endTime;
}
