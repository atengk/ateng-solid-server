package io.github.atengk.solid.ext.member.storage.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberClient;
import org.apache.ibatis.annotations.Mapper;

/**
 * C 端外部终端应用配置表持久层 Mapper。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Mapper
public interface ExtMemberClientMapper extends BaseMapper<ExtMemberClient> {
}
