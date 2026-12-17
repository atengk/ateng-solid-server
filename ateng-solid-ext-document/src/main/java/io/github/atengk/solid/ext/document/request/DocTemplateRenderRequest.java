package io.github.atengk.solid.ext.document.request;

import io.github.atengk.solid.common.spi.document.DocumentGovernanceSpec;
import io.github.atengk.solid.common.spi.document.DocumentOutputFormat;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.Map;

/**
 * 单份文档模板试渲染或正式套打请求体（覆写 {@link #toString()} 严禁输出变量值或口令明文）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class DocTemplateRenderRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 业务渲染变量映射（图片/印章变量严禁传入外部 HTTP URL）
     */
    private Map<String, Object> variables;

    /**
     * 印章变量名到受权视觉印章主键的映射
     */
    private Map<String, Long> sealBindings;

    /**
     * 输出格式（ORIGINAL 保持原格式 / PDF 调用 Gotenberg 一步转 PDF）
     */
    private DocumentOutputFormat outputFormat = DocumentOutputFormat.ORIGINAL;

    /**
     * 可选 PDF 固定安全治理组合管线配置（仅输出为 PDF 时生效）
     */
    private DocumentGovernanceSpec governance;

    /**
     * 是否试渲染（true 时强制使用 TRIAL_TEMP 24h 临时策略与 TEMPLATE_TRIAL 分类）
     */
    private Boolean trial = Boolean.FALSE;

    /**
     * 产物保留策略（TRIAL_TEMP / STANDARD / PERMANENT，缺省取模板默认策略）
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
        return "DocTemplateRenderRequest[variableCount=" + (variables != null ? variables.size() : 0)
                + ", sealBindingCount=" + (sealBindings != null ? sealBindings.size() : 0)
                + ", outputFormat=" + outputFormat
                + ", governance=" + governance
                + ", trial=" + trial
                + ", retentionPolicy=" + retentionPolicy
                + ", bizType=" + bizType
                + ", bizNo=" + bizNo + "]";
    }
}
