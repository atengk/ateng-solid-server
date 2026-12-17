package io.github.atengk.solid.ext.document.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 独立高危 PDF 去密导出请求体（覆写 {@link #toString()} 严禁输出源口令明文）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class DocGovernDecryptRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 上传新大 PDF 的会话令牌（与 sourceRecordId 二选一）
     */
    @Size(max = 128, message = "上传会话令牌长度不能超过 128")
    private String uploadToken;

    /**
     * 既有未清理 PDF 台账主键（与 uploadToken 二选一）
     */
    private Long sourceRecordId;

    /**
     * 待解开的源 PDF 文档口令
     */
    @NotBlank(message = "待解开的源 PDF 口令不能为空")
    @Size(max = 256, message = "源口令长度不能超过 256")
    private String sourcePassword;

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
        return "DocGovernDecryptRequest[hasUploadToken=" + (uploadToken != null && !uploadToken.isBlank())
                + ", sourceRecordId=" + sourceRecordId
                + ", hasSourcePassword=" + (sourcePassword != null && !sourcePassword.isBlank())
                + ", retentionPolicy=" + retentionPolicy
                + ", bizType=" + bizType
                + ", bizNo=" + bizNo + "]";
    }
}
