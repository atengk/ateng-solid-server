package io.github.atengk.solid.ext.portal.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 门户商机留资跟进时间线只追加审计表实体（映射无软删只追加表 {@code ext_portal_lead_log}，不含更新列，一经落盘不可修改或删除）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@NoArgsConstructor
@ToString
@TableName("ext_portal_lead_log")
public class ExtPortalLeadLog implements TenantAware<Long>, Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 主键（雪花 ID）
     */
    @TableId(type = IdType.ASSIGN_ID)
    private Long id;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 关联留资线索主键
     */
    private Long leadId;

    /**
     * 动作类型（{@code CREATE}/{@code STATUS_CHANGE}/{@code ASSIGN}/{@code FOLLOW_NOTE}）
     */
    private String actionType;

    /**
     * 变更前状态
     */
    private String fromStatus;

    /**
     * 变更后状态
     */
    private String toStatus;

    /**
     * 操作人用户主键（匿名提交时为 {@code null}）
     */
    private Long operatorUserId;

    /**
     * 操作人姓名快照
     */
    private String operatorName;

    /**
     * 跟进说明或系统记录内容
     */
    private String content;

    /**
     * 创建人账号
     */
    @TableField(fill = FieldFill.INSERT)
    private String createBy;

    /**
     * 创建时间
     */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
