package io.github.atengk.solid.ext.auth.mfa.storage.mapper;

import io.github.atengk.boot.mybatisplus.mapper.AtengBaseMapper;
import io.github.atengk.solid.ext.auth.mfa.storage.entity.ExtUserMfaRecovery;

/**
 * 用户 MFA 一次性紧急恢复码持久层 Mapper。
 *
 * @author Ateng
 * @since 2026-12-11
 */
public interface ExtUserMfaRecoveryMapper extends AtengBaseMapper<ExtUserMfaRecovery> {
}
