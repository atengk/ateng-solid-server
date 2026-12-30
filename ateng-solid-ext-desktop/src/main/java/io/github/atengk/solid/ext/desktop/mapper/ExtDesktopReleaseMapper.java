package io.github.atengk.solid.ext.desktop.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.desktop.entity.ExtDesktopRelease;
import org.apache.ibatis.annotations.Mapper;

/**
 * 平台全局桌面版本发布表（{@code ext_desktop_release}）MyBatis-Plus 持久层映射器。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Mapper
public interface ExtDesktopReleaseMapper extends BaseMapper<ExtDesktopRelease> {
}
