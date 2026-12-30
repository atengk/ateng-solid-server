package io.github.atengk.solid.ext.notice.mapper;

import io.github.atengk.boot.mybatisplus.mapper.AtengBaseMapper;
import io.github.atengk.solid.ext.notice.entity.ExtNoticeUserPref;

/**
 * 用户跨端通知免打扰偏好持久层 Mapper（仅在 {@code ateng.solid.ext.notice.enabled=true} 时由自动装配注册）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
public interface ExtNoticeUserPrefMapper extends AtengBaseMapper<ExtNoticeUserPref> {
}
