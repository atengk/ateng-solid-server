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
 * 个人效率空间 Markdown 便签持久层实体，映射 {@code ext_ws_note} 表，
 * 继承 {@link BaseFullEntity} 携带乐观锁版本号与主键占位软删墓碑标识。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_ws_note")
public class ExtWsNote extends BaseFullEntity implements TenantAware<Long> {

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
     * 便签标题
     */
    private String title;

    /**
     * Markdown 正文内容
     */
    private String content;

    /**
     * 是否置顶（0否 1是）
     */
    private Integer pinned;

    /**
     * 标签 JSON 数组字符串（可空）
     */
    private String tagsJson;

    /**
     * 客户端最近修改时间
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
