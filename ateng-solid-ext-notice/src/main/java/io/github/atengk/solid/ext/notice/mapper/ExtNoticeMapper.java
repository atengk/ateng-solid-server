package io.github.atengk.solid.ext.notice.mapper;

import io.github.atengk.boot.mybatisplus.mapper.AtengBaseMapper;
import io.github.atengk.solid.ext.notice.entity.ExtNotice;

/**
 * 通知公告与站内信主表持久层 Mapper（仅在 {@code ateng.solid.ext.notice.enabled=true} 时由自动装配注册）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
public interface ExtNoticeMapper extends AtengBaseMapper<ExtNotice> {
}
