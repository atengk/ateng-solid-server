package io.github.atengk.solid.common.spi.document;

import java.io.Serial;
import java.io.Serializable;
import java.util.Map;

/**
 * 模板套打渲染指令（覆写 {@link #toString()} 严禁输出变量值或口令明文）。
 *
 * @param tenantId         归属工作租户主键
 * @param operatorUserId   发起操作人用户主键
 * @param operatorUsername 发起操作人账号快照
 * @param templateCode     模板唯一编码（本租户优先，平台共享兜底）
 * @param variables        模板变量映射（严禁在印章/图片变量中传入外部 URL）
 * @param sealBindings     印章占位符名到受权视觉印章主键的映射
 * @param outputFormat     输出格式（原格式或转换为 PDF）
 * @param governance       可选 PDF 保护治理配置（转换为 PDF 或 PDF 表单模板时生效）
 * @param retentionPolicy  产物保留策略（默认 {@code STANDARD}）
 * @param persistRecord    是否持久化归档台账与产物（默认 {@code true}）
 * @param returnBytes      是否在结果中额外返回有界字节数组（默认 {@code false}）
 * @param bizType          关联上游业务域标识
 * @param bizNo            关联上游业务单据号
 * @author Ateng
 * @since 2026-12-17
 */
public record DocumentRenderCommand(
        Long tenantId,
        Long operatorUserId,
        String operatorUsername,
        String templateCode,
        Map<String, Object> variables,
        Map<String, Long> sealBindings,
        DocumentOutputFormat outputFormat,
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
        return "DocumentRenderCommand[tenantId=" + tenantId
                + ", operatorUserId=" + operatorUserId
                + ", operatorUsername=" + operatorUsername
                + ", templateCode=" + templateCode
                + ", variableCount=" + (variables != null ? variables.size() : 0)
                + ", sealBindingCount=" + (sealBindings != null ? sealBindings.size() : 0)
                + ", outputFormat=" + outputFormat
                + ", governance=" + governance
                + ", retentionPolicy=" + retentionPolicy
                + ", persistRecord=" + persistRecord
                + ", returnBytes=" + returnBytes
                + ", bizType=" + bizType
                + ", bizNo=" + bizNo + "]";
    }
}
