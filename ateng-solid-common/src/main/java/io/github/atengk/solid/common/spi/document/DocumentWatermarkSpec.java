package io.github.atengk.solid.common.spi.document;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * PDF 防泄密物理水印配置（仅支持文本或受权视觉印章标识平铺，严禁传入外部图片 URL）。
 *
 * @param text        平铺水印文本（允许合规会话宏占位符，服务端限长校验）
 * @param imageSealId 平铺水印图片关联的受权视觉印章主键（与文本模式二选一或组合）
 * @param layer       水印叠加层级（覆盖或衬底）
 * @param opacity     不透明度（建议 {@code 0.05 ~ 1.0}）
 * @param rotation    倾斜角度（度）
 * @param fontSize    字体大小（磅）
 * @param colorHex    十六进制颜色值（如 {@code "#64748B"}）
 * @param targetPages 指定加印页码列表（1-based，空表示全部页面）
 * @param skipPages   跳过加印页码列表（1-based）
 * @author Ateng
 * @since 2026-12-17
 */
public record DocumentWatermarkSpec(
        String text,
        Long imageSealId,
        DocumentWatermarkLayer layer,
        Float opacity,
        Float rotation,
        Float fontSize,
        String colorHex,
        List<Integer> targetPages,
        List<Integer> skipPages
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
