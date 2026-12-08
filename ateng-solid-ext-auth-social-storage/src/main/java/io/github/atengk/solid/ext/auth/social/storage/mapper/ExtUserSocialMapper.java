package io.github.atengk.solid.ext.auth.social.storage.mapper;

import io.github.atengk.boot.mybatisplus.mapper.AtengBaseMapper;
import io.github.atengk.solid.ext.auth.social.storage.entity.ExtUserSocial;

/**
 * 用户第三方社交账号绑定持久层 Mapper（仅在 {@code ateng.solid.ext.auth-social.enabled=true} 时由自动装配注册）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
public interface ExtUserSocialMapper extends AtengBaseMapper<ExtUserSocial> {
}
