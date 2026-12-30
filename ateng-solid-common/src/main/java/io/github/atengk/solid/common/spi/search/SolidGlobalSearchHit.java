package io.github.atengk.solid.common.spi.search;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 跨扩展全局聚合检索的单条不可变命中项，统一收敛展示摘要与站内深链跳转协议。
 *
 * @param category  命中所属类别常量（参见 {@link SolidGlobalSearchCategories}）
 * @param id        命中业务主键字符串（避免前端 53 位精度丢失并兼容非数值主键）
 * @param title     命中主标题
 * @param subtitle  命中副标题或摘要说明（可为空）
 * @param badge     命中状态或标签徽章文案（可为空）
 * @param bizUrl    合规站内相对深链路径（以单 {@code /} 开头，可为空）
 * @param updatedAt 业务最近更新时间（可为空）
 * @author Ateng
 * @since 2026-12-30
 */
public record SolidGlobalSearchHit(
        String category,
        String id,
        String title,
        String subtitle,
        String badge,
        String bizUrl,
        LocalDateTime updatedAt
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;
}
