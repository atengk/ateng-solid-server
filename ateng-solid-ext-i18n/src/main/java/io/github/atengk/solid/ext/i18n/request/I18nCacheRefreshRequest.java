package io.github.atengk.solid.ext.i18n.request;

import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 手动刷新多语言 L2 缓存并广播集群失效请求载荷（为空时全量刷新）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Data
public class I18nCacheRefreshRequest {

    /**
     * 可选指定刷新的语种标签（为空表示刷新全部启用语种）
     */
    @Size(max = 32, message = "语种标签长度不能超过 32 个字符")
    private String localeCode;
}
