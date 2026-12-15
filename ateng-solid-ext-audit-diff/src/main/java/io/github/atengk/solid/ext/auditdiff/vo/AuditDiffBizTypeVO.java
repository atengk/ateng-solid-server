package io.github.atengk.solid.ext.auditdiff.vo;

import java.io.Serial;
import java.io.Serializable;

/**
 * 变更审计支持业务类型下拉选项视图对象。
 *
 * @param bizType 业务类型编码
 * @param bizName 业务中文展示名称
 * @author Ateng
 * @since 2026-12-15
 */
public record AuditDiffBizTypeVO(
        String bizType,
        String bizName
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
