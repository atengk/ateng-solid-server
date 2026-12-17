package io.github.atengk.solid.common.spi.document;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * PDF 固定安全治理组合管线配置（覆写 {@link #toString()} 严禁输出源文档口令明文）。
 * <p>
 * 服务端强制按确定性安全拓扑顺序依次执行：源口令解开 → 表单展平 → 物理涂黑 → 视觉盖章 → 防泄密水印 → 256-AES 加密。
 * </p>
 *
 * @param sourcePassword 源 PDF 已设置的打开或管理口令
 * @param flattenForms   是否将 AcroForm 表单域展平固化
 * @param redact         物理涂黑脱敏配置
 * @param seals          视觉印章列表
 * @param watermark      防泄密物理水印配置
 * @param security       256-AES 口令与权限保护配置
 * @author Ateng
 * @since 2026-12-17
 */
public record DocumentGovernanceSpec(
        String sourcePassword,
        Boolean flattenForms,
        DocumentRedactSpec redact,
        List<DocumentSealSpec> seals,
        DocumentWatermarkSpec watermark,
        DocumentSecuritySpec security
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Override
    public String toString() {
        return "DocumentGovernanceSpec[hasSourcePassword=" + (sourcePassword != null && !sourcePassword.isBlank())
                + ", flattenForms=" + flattenForms
                + ", hasRedact=" + (redact != null)
                + ", sealCount=" + (seals != null ? seals.size() : 0)
                + ", hasWatermark=" + (watermark != null)
                + ", security=" + security + "]";
    }
}
