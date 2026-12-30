package io.github.atengk.solid.ext.workflow.mapper;

import io.github.atengk.boot.mybatisplus.mapper.AtengBaseMapper;
import io.github.atengk.solid.ext.workflow.entity.ExtWfApprovalPhrase;

/**
 * 个人常用审批语持久层 Mapper（仅在 {@code ateng.solid.ext.workflow.enabled=true} 时由自动装配注册）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
public interface ExtWfApprovalPhraseMapper extends AtengBaseMapper<ExtWfApprovalPhrase> {
}
