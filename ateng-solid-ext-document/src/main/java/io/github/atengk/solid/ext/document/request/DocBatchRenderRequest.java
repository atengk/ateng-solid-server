package io.github.atengk.solid.ext.document.request;

import io.github.atengk.solid.common.spi.document.DocumentGovernanceSpec;
import io.github.atengk.solid.common.spi.document.DocumentOutputFormat;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;
import java.util.Map;

/**
 * JSON 行数组批量套打打包 ZIP 请求体（覆写 {@link #toString()} 严禁输出行变量值或口令明文）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class DocBatchRenderRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 批量渲染数据行列表（同步 <= 20 份，异步 <= 200 份）
     */
    @NotEmpty(message = "批量渲染数据行不能为空")
    private List<Map<String, Object>> rows;

    /**
     * 共享印章变量绑定映射
     */
    private Map<String, Long> sealBindings;

    /**
     * 输出格式（ORIGINAL / PDF）
     */
    private DocumentOutputFormat outputFormat = DocumentOutputFormat.ORIGINAL;

    /**
     * 可选 PDF 保护治理配置（异步模式严禁携带任何加密或源口令）
     */
    private DocumentGovernanceSpec governance;

    /**
     * 产物保留策略（TRIAL_TEMP / STANDARD / PERMANENT）
     */
    @Size(max = 32, message = "保留策略长度不能超过 32")
    private String retentionPolicy;

    /**
     * 是否优先以异步任务模式提交（仅当异步任务中心可用时生效）
     */
    private Boolean async;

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
        return "DocBatchRenderRequest[rowCount=" + (rows != null ? rows.size() : 0)
                + ", sealBindingCount=" + (sealBindings != null ? sealBindings.size() : 0)
                + ", outputFormat=" + outputFormat
                + ", governance=" + governance
                + ", retentionPolicy=" + retentionPolicy
                + ", async=" + async
                + ", bizType=" + bizType
                + ", bizNo=" + bizNo + "]";
    }
}
