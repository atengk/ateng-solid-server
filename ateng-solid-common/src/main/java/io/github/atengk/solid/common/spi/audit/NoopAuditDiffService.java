package io.github.atengk.solid.common.spi.audit;

import io.github.atengk.boot.core.audit.OperateTypeEnum;

import java.util.Map;

/**
 * 零开销字段变更审计空实现，在审计扩展未装配或已关闭时保证核心系统域无感退避。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class NoopAuditDiffService implements AuditDiffService {

    @Override
    public boolean isEnabled() {
        return false;
    }

    @Override
    public void record(AuditDiffCommand command) {
    }

    @Override
    public void recordObjectDiff(String bizType, String bizName, String bizId, String bizLabel,
                                 OperateTypeEnum operateType, Object before, Object after,
                                 Map<String, Object> extra) {
    }
}
