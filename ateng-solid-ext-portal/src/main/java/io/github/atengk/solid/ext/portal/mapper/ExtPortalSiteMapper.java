package io.github.atengk.solid.ext.portal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.portal.entity.ExtPortalSite;
import org.apache.ibatis.annotations.Mapper;

/**
 * 门户站点配置主表持久层映射（{@code ext_portal_site}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Mapper
public interface ExtPortalSiteMapper extends BaseMapper<ExtPortalSite> {
}
