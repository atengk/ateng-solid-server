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
 * 门户页头/页脚两级导航树实体（无软删物理删除，映射 {@code ext_portal_nav}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_portal_nav")
public class ExtPortalNav extends BaseEntity implements TenantAware<Long> {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 所属租户主键
     */
    private Long tenantId;

    /**
     * 关联站点主键
     */
    private Long siteId;

    /**
     * 导航位置（{@code HEADER} / {@code FOOTER}）
     */
    private String position;

    /**
     * 父节点主键（0 为顶层，最多两级）
     */
    private Long parentId;

    /**
     * 多语种导航标题 JSON
     */
    private String titleI18nJson;

    /**
     * 链接类型（{@code INTERNAL} / {@code EXTERNAL} / {@code GROUP}）
     */
    private String linkType;

    /**
     * 站内相对路径或外部安全链接
     */
    private String linkUrl;

    /**
     * 是否新窗口打开（1是 0否）
     */
    private Integer openNewTab;

    /**
     * 排序号（升序）
     */
    private Integer sort;

    /**
     * 是否显示（1显示 0隐藏）
     */
    private Integer visible;
}
