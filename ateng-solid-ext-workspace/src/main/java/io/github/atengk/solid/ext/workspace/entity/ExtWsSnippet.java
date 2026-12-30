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
 * 个人效率空间常用文本片段持久层实体，映射 {@code ext_ws_snippet} 表，
 * 支持快捷触发词、分类管理、墓碑优先与 {@code clientUpdatedAt} LWW 离线收敛语义。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_ws_snippet")
public class ExtWsSnippet extends BaseFullEntity implements TenantAware<Long> {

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
     * 文本片段标题
     */
    private String title;

    /**
     * 快捷触发词（可空）
     */
    private String shortcut;

    /**
     * 自定义分组分类（可空）
     */
    private String category;

    /**
     * 片段正文内容
     */
    private String content;

    /**
     * 累计使用次数
     */
    private Integer useCount;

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
