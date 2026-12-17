package io.github.atengk.solid.common.spi.document;

import java.io.Serial;
import java.io.Serializable;

/**
 * PDF 安全治理执行指令（覆写 {@link #toString()} 严禁输出文件字节或口令明文）。
 *
 * @param tenantId         归属工作租户主键
 * @param operatorUserId   发起操作人用户主键
 * @param operatorUsername 发起操作人账号快照
 * @param sourcePdfBytes   待治理源 PDF 字节数组（受上限保护）
 * @param sourceFilename   源 PDF 展示文件名
 * @param governance       固定安全治理组合管线配置
 * @param retentionPolicy  产物保留策略（默认 {@code STANDARD}）
 * @param persistRecord    是否持久化归档台账与产物（默认 {@code true}）
 * @param returnBytes      是否在结果中额外返回有界字节数组（默认 {@code false}）
 * @param bizType          关联上游业务域标识
 * @param bizNo            关联上游业务单据号
 * @author Ateng
 * @since 2026-12-17
 */
public record DocumentGovernCommand(
        Long tenantId,
        Long operatorUserId,
        String operatorUsername,
        byte[] sourcePdfBytes,
        String sourceFilename,
        DocumentGovernanceSpec governance,
        DocumentRetentionPolicy retentionPolicy,
        Boolean persistRecord,
        Boolean returnBytes,
        String bizType,
        String bizNo
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Override
    public String toString() {
        return "DocumentGovernCommand[tenantId=" + tenantId
                + ", operatorUserId=" + operatorUserId
                + ", operatorUsername=" + operatorUsername
                + ", sourceFilename=" + sourceFilename
                + ", sourceSize=" + (sourcePdfBytes != null ? sourcePdfBytes.length : 0)
                + ", governance=" + governance
                + ", retentionPolicy=" + retentionPolicy
                + ", persistRecord=" + persistRecord
                + ", returnBytes=" + returnBytes
                + ", bizType=" + bizType
                + ", bizNo=" + bizNo + "]";
    }
}
