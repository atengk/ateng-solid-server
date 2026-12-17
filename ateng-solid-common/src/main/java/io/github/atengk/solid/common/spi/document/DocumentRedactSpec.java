package io.github.atengk.solid.common.spi.document;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * PDF 不可逆物理涂黑脱敏配置。
 *
 * @param keywords      待涂黑敏感关键字列表
 * @param ignoreCase    关键字匹配是否忽略大小写
 * @param areas         指定页与坐标矩形涂黑区域列表
 * @param stripMetadata 涂黑后是否同步剥离文档 Info 与 XMP 元数据
 * @author Ateng
 * @since 2026-12-17
 */
public record DocumentRedactSpec(
        List<String> keywords,
        Boolean ignoreCase,
        List<DocumentRedactAreaSpec> areas,
        Boolean stripMetadata
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
