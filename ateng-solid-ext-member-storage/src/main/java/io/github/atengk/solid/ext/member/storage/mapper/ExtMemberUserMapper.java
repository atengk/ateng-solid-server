package io.github.atengk.solid.ext.member.storage.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberUser;
import org.apache.ibatis.annotations.Mapper;

/**
 * C 端会员主表持久层 Mapper。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Mapper
public interface ExtMemberUserMapper extends BaseMapper<ExtMemberUser> {
}
