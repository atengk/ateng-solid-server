package io.github.atengk.solid.ext.portal.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import io.github.atengk.boot.mybatisplus.entity.BaseEntity;
import io.github.atengk.boot.mybatisplus.entity.TenantAware;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.io.Serial;

/**
 * 门户首页受控结构化区块主表实体（映射无软删物理删除表 {@code ext_portal_page_block}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_portal_page_block")
public class ExtPortalPageBlock extends BaseEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 关联门户站点主键
     */
    private Long siteId;

    /**
     * 所属页面标识（默认 {@code HOME}）
     */
    private String pageKey;

    /**
     * 10 类白名单结构化区块类型编码
     */
    private String blockType;

    /**
     * 区块唯一编码（同站点同页面唯一）
     */
    private String blockCode;

    /**
     * 区块发布状态（{@code DRAFT} / {@code PUBLISHED}）
     */
    private String status;

    /**
     * 是否启用展示（1启用 0隐藏）
     */
    private Integer enabled;

    /**
     * 排序号（升序）
     */
    private Integer sort;

    /**
     * 语种无关结构化配置 JSON（上限 64KB）
     */
    private String configJson;
}
