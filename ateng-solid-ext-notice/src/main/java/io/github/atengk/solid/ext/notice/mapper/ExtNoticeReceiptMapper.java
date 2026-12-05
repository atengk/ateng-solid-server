package io.github.atengk.solid.ext.notice.mapper;

import io.github.atengk.boot.mybatisplus.mapper.AtengBaseMapper;
import io.github.atengk.solid.ext.notice.entity.ExtNoticeReceipt;

/**
 * 通知阅读与个人隐藏回执持久层 Mapper（仅在 {@code ateng.solid.ext.notice.enabled=true} 时由自动装配注册）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
public interface ExtNoticeReceiptMapper extends AtengBaseMapper<ExtNoticeReceipt> {
}
