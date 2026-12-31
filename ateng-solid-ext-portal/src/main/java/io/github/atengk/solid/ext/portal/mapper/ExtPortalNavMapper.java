package io.github.atengk.solid.ext.portal.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.portal.entity.ExtPortalNav;
import org.apache.ibatis.annotations.Mapper;

/**
 * 门户两级导航树持久层映射（{@code ext_portal_nav}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Mapper
public interface ExtPortalNavMapper extends BaseMapper<ExtPortalNav> {
}
