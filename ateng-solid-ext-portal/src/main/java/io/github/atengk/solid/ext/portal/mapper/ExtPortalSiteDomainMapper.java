package io.github.atengk.solid.ext.portal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.portal.entity.ExtPortalSiteDomain;
import org.apache.ibatis.annotations.Mapper;

/**
 * 门户独立域名映射表持久层映射（{@code ext_portal_site_domain}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Mapper
public interface ExtPortalSiteDomainMapper extends BaseMapper<ExtPortalSiteDomain> {
}
