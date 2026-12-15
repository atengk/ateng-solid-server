package io.github.atengk.solid.ext.auditdiff.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 变更审计完整详情视图对象（含服务端集合芯片归并后的对比明细与脱敏扩展元数据）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditDiffDetailVO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 主键 ID
     */
    private Long id;

    /**
     * 全链路追踪标识
     */
    private String traceId;

    /**
     * 业务类型编码
     */
    private String bizType;

    /**
     * 业务中文展示名称
     */
    private String bizName;

    /**
     * 业务主键字符串
     */
    private String bizId;

    /**
     * 变更瞬间目标对象可读名称
     */
    private String bizLabel;

    /**
     * 操作类型编码
     */
    private Integer operateType;

    /**
     * 操作人用户 ID
     */
    private Long operatorUserId;

    /**
     * 操作人账号或昵称快照
     */
    private String operatorUserName;

    /**
     * 代理前原始用户 ID
     */
    private Long originalUserId;

    /**
     * 是否处于模拟或代理态
     */
    private Boolean runAs;

    /**
     * 本次保留落盘的变更字段条目数
     */
    private Integer changedCount;

    /**
     * 截断前实际发生变更的总条目数
     */
    private Integer totalChangedCount;

    /**
     * 是否触发截断护栏
     */
    private Boolean truncated;

    /**
     * 人类可读变更摘要
     */
    private String changeSummary;

    /**
     * 变更发生时间
     */
    private LocalDateTime occurredAt;

    /**
     * 归并及纵深脱敏后的结构化字段对比明细列表
     */
    @Builder.Default
    private List<AuditDiffItemVO> items = Collections.emptyList();

    /**
     * 脱敏扩展元数据映射
     */
    @Builder.Default
    private Map<String, Object> extra = Collections.emptyMap();
}
