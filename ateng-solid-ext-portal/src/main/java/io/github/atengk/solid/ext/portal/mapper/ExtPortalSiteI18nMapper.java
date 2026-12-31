package io.github.atengk.solid.ext.portal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.portal.entity.ExtPortalSiteI18n;
import org.apache.ibatis.annotations.Mapper;

/**
 * 门户站点多语种从表持久层映射（{@code ext_portal_site_i18n}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Mapper
public interface ExtPortalSiteI18nMapper extends BaseMapper<ExtPortalSiteI18n> {
}
