package io.github.atengk.solid.ext.auditdiff.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseIdEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 字段级数据变更 Diff 审计只读持久层实体（行级多租户隔离，无逻辑删除与乐观锁）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_audit_diff")
public class ExtAuditDiff extends BaseIdEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 记录归属租户主键（平台共享表固定为 {@code 0}，个人中心固定为操作人 {@code ownerTenantId}）
     */
    private Long tenantId;

    /**
     * 全链路追踪标识（可空，支持 {@code 1:N} 共享同一追踪号）
     */
    private String traceId;

    /**
     * 业务对象类型编码（如 {@code sys_user}、{@code sys_config}）
     */
    private String bizType;

    /**
     * 业务对象中文展示名称
     */
    private String bizName;

    /**
     * 目标业务主键字符串
     */
    private String bizId;

    /**
     * 变更瞬间目标业务对象可读名称快照
     */
    private String bizLabel;

    /**
     * 操作类型整型编码（对齐 {@code OperateTypeEnum.code}）
     */
    private Integer operateType;

    /**
     * 操作人用户主键
     */
    private Long operatorUserId;

    /**
     * 操作人账号或昵称快照
     */
    private String operatorUserName;

    /**
     * RunAs 或代理态前的原始用户主键
     */
    private Long originalUserId;

    /**
     * 是否处于身份模拟或代理态（{@code 0=否，1=是}）
     */
    private Integer runAs;

    /**
     * 本次保留落盘的变更字段条目数
     */
    private Integer changedCount;

    /**
     * 截断前实际发生变更的总条目数
     */
    private Integer totalChangedCount;

    /**
     * 是否触发单值、条目或摘要截断（{@code 0=否，1=是}）
     */
    private Integer truncated;

    /**
     * 人类可读变更摘要
     */
    private String changeSummary;

    /**
     * 原始结构化对比明细列表 JSON（包含三道安全防线及双存译文）
     */
    private String diffItemsJson;

    /**
     * 脱敏扩展元数据 JSON
     */
    private String extraJson;

    /**
     * 业务主线程冻结的变更发生时间戳
     */
    private LocalDateTime occurredAt;

    /**
     * 创建人标识
     */
    private String createBy;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

    /**
     * 更新时间
     */
    private LocalDateTime updateTime;
}
