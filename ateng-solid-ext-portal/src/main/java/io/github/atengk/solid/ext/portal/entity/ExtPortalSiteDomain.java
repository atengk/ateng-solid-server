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
 * 门户独立域名映射表实体（无软删物理删除，映射 {@code ext_portal_site_domain}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@NoArgsConstructor
@ToString(callSuper = true)
@TableName("ext_portal_site_domain")
public class ExtPortalSiteDomain extends BaseEntity implements TenantAware<Long> {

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
     * 规范化小写 FQDN 域名（全局唯一）
     */
    private String domain;

    /**
     * 是否权威主域名（1是 0否）
     */
    private Integer isPrimary;

    /**
     * 启用状态（1启用 0停用）
     */
    private Integer status;

    /**
     * 备注说明
     */
    private String remark;
}
