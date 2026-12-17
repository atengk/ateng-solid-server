package io.github.atengk.solid.ext.document.request;

import io.github.atengk.solid.common.spi.document.DocumentGovernanceSpec;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 固定 6 步安全治理管道执行请求体（二选一提供 {@code uploadToken} 或 {@code sourceRecordId}，覆写 {@link #toString()} 隐藏口令）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class DocGovernExecuteRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 上传新大 PDF 的会话令牌（与 sourceRecordId 二选一）
     */
    @Size(max = 128, message = "上传会话令牌长度不能超过 128")
    private String uploadToken;

    /**
     * 既有未清理 PDF 台账主键（用于二次治理，与 uploadToken 二选一）
     */
    private Long sourceRecordId;

    /**
     * 固定安全治理组合管线配置
     */
    private DocumentGovernanceSpec governance;

    /**
     * 输出产物保留策略（TRIAL_TEMP / STANDARD / PERMANENT）
     */
    @Size(max = 32, message = "保留策略长度不能超过 32")
    private String retentionPolicy;

    /**
     * 关联业务域标签
     */
    @Size(max = 64, message = "业务域标签长度不能超过 64")
    private String bizType;

    /**
     * 关联业务单据号
     */
    @Size(max = 64, message = "业务单据号长度不能超过 64")
    private String bizNo;

    @Override
    public String toString() {
        return "DocGovernExecuteRequest[hasUploadToken=" + (uploadToken != null && !uploadToken.isBlank())
                + ", sourceRecordId=" + sourceRecordId
                + ", governance=" + governance
                + ", retentionPolicy=" + retentionPolicy
                + ", bizType=" + bizType
                + ", bizNo=" + bizNo + "]";
    }
}
