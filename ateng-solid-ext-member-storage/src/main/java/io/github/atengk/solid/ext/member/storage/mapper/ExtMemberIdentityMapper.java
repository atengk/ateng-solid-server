package io.github.atengk.solid.ext.member.storage.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberIdentity;
import org.apache.ibatis.annotations.Mapper;

/**
 * C 端会员渠道身份绑定表持久层 Mapper。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Mapper
public interface ExtMemberIdentityMapper extends BaseMapper<ExtMemberIdentity> {
}
