package io.github.atengk.solid.common.spi.task;

import java.io.Serial;
import java.io.Serializable;

/**
 * 编程式异步任务提交指令（覆写 {@link #toString()} 严禁输出参数明文内容）。
 *
 * @param tenantId              任务所属工作租户主键
 * @param operatorUserId        提交操作人用户主键
 * @param operatorUsername      提交操作人账号快照
 * @param operatorOwnerTenantId 提交操作人自身归属租户主键
 * @param operatorSuperAdmin    提交瞬间是否持有平台超级管理员身份
 * @param taskCode              业务处理器唯一编码
 * @param taskName              面向用户的任务展示名称（可空，默认取处理器展示名）
 * @param paramsJson            业务参数 JSON 字符串
 * @param sourceObjectKey       导入源文件对象存储键（无需源文件时可为空）
 * @param sourceFilename        导入源文件原始文件名
 * @param sourceFileSize        导入源文件字节大小
 * @author Ateng
 * @since 2026-12-15
 */
public record AsyncTaskSubmitCommand(
        Long tenantId,
        Long operatorUserId,
        String operatorUsername,
        Long operatorOwnerTenantId,
        boolean operatorSuperAdmin,
        String taskCode,
        String taskName,
        String paramsJson,
        String sourceObjectKey,
        String sourceFilename,
        long sourceFileSize
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Override
    public String toString() {
        return "AsyncTaskSubmitCommand[tenantId=" + tenantId
                + ", operatorUserId=" + operatorUserId
                + ", operatorUsername=" + operatorUsername
                + ", operatorOwnerTenantId=" + operatorOwnerTenantId
                + ", operatorSuperAdmin=" + operatorSuperAdmin
                + ", taskCode=" + taskCode
                + ", taskName=" + taskName
                + ", hasParams=" + (paramsJson != null && !paramsJson.isBlank())
                + ", sourceObjectKey=" + sourceObjectKey
                + ", sourceFilename=" + sourceFilename
                + ", sourceFileSize=" + sourceFileSize + "]";
    }
}
