package io.github.atengk.solid.ext.portal.search;

import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.ext.portal.vo.PortalSearchHitVO;

import java.util.List;

/**
 * 门户公开 5 类全站聚合检索引擎扩展接口（默认内置双库 ANSI {@code LIKE ESCAPE '!'} 实现，便于未来无缝替换为全文检索引擎）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
public interface PortalSearchEngine {

    /**
     * 在当前租户上下文内按目标语种跨允许类型执行公开已发布内容聚合检索（严格过滤次语种缺译条目）。
     *
     * @param tenantId      目标站点租户主键
     * @param localeCode    目标协商语种编码
     * @param defaultLocale 站点默认语种编码（用于分类名回退展示）
     * @param keyword       规范化搜索关键词（1~64 字符）
     * @param entryTypes    目标检索类型列表（限定在 {@code PRODUCT}/{@code CASE}/{@code NEWS}/{@code NOTICE}/{@code DOC} 内）
     * @param current       当前页码（从 1 开始）
     * @param size          每页条数（上限 50）
     * @return 分页搜索命中结果
     */
    PageResult<PortalSearchHitVO> search(
            Long tenantId,
            String localeCode,
            String defaultLocale,
            String keyword,
            List<String> entryTypes,
            long current,
            long size
    );
}
