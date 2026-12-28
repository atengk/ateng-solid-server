package io.github.atengk.solid.ext.member.storage.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberAppVersion;
import org.apache.ibatis.annotations.Mapper;

/**
 * C 端原生 App 三态版本发布表持久层 Mapper。
 *
 * @author Ateng
 * @since 2026-12-28
 */
@Mapper
public interface ExtMemberAppVersionMapper extends BaseMapper<ExtMemberAppVersion> {
}
