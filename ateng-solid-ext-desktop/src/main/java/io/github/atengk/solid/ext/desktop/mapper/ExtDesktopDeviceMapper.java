package io.github.atengk.solid.ext.desktop.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.desktop.entity.ExtDesktopDevice;
import org.apache.ibatis.annotations.Mapper;

/**
 * 租户隔离桌面终端信任台账表（{@code ext_desktop_device}）持久层 Mapper。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Mapper
public interface ExtDesktopDeviceMapper extends BaseMapper<ExtDesktopDevice> {
}
