package io.github.atengk.solid.ext.workspace.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;

/**
 * 个人效率空间单调同步游标持久层实体，映射无软删表 {@code ext_ws_sync_cursor}，
 * 在推送事务内以用户级行锁为 3 张工作空间业务表分配严格递增的无间隙 {@code sync_seq}。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_ws_sync_cursor")
public class ExtWsSyncCursor extends BaseEntity implements TenantAware<Long> {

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
     * 当前用户已分配的最新个人同步游标序号
     */
    private Long lastSeq;
}
