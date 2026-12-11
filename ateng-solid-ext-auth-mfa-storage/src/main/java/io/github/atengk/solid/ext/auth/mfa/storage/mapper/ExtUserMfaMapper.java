package io.github.atengk.solid.ext.auth.mfa.storage.mapper;

import io.github.atengk.boot.mybatisplus.mapper.AtengBaseMapper;
import io.github.atengk.solid.ext.auth.mfa.storage.entity.ExtUserMfa;

/**
 * 用户 TOTP 多因素认证凭据持久层 Mapper。
 *
 * @author Ateng
 * @since 2026-12-11
 */
public interface ExtUserMfaMapper extends AtengBaseMapper<ExtUserMfa> {
}
