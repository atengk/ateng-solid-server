package io.github.atengk.solid.ext.workspace.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseFullEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.time.LocalDateTime;

/**
 * 个人效率空间三列待办看板持久层实体，映射 {@code ext_ws_todo} 表，
 * 支持墓碑优先与 {@code clientUpdatedAt} LWW 离线收敛语义。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_ws_todo")
public class ExtWsTodo extends BaseFullEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属归属租户主键（0 为平台默认租户）
     */
    private Long tenantId;

    /**
     * 所属内部员工主键
     */
    private Long ownerUserId;

    /**
     * 客户端离线幂等键（同用户唯一）
     */
    private String clientUid;

    /**
     * 待办标题
     */
    private String title;

    /**
     * 待办补充描述（可空）
     */
    private String description;

    /**
     * 看板状态（{@code TODO} / {@code DOING} / {@code DONE}）
     */
    private String status;

    /**
     * 优先级（{@code LOW} / {@code MEDIUM} / {@code HIGH}）
     */
    private String priority;

    /**
     * 截止时间（可空）
     */
    private LocalDateTime dueTime;

    /**
     * 同列排序权重
     */
    private Integer sortOrder;

    /**
     * 完成时间（可空）
     */
    private LocalDateTime completedTime;

    /**
     * 客户端最近修改时间（LWW 裁决基准）
     */
    private LocalDateTime clientUpdatedAt;

    /**
     * 用户级全局单调同步游标序号
     */
    private Long syncSeq;

    /**
     * 逻辑删除墓碑时间（活跃态为 {@code null}）
     */
    private LocalDateTime deletedAt;
}
