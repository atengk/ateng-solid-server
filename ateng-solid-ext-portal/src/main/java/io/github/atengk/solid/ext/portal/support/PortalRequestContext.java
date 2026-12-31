package io.github.atengk.solid.ext.portal.support;

/**
 * 公开门户请求归一化只读值对象（由控制器边界从 HTTP 请求提取，确保业务与支撑层零 Servlet 依赖）。
 *
 * @param normalizedHost 规范化外网主机名（可为空）
 * @param siteCode       受控兜底站点编码（来自 {@code X-Portal-Site-Code} 或 {@code ?siteCode=}，可为空）
 * @param explicitLocale 显式请求的语种编码（来自 {@code ?locale=} 或 {@code X-Locale}，可为空）
 * @param previewToken   可选草稿预览令牌（{@code ptk_...}，可为空）
 * @param clientIp       客户端真实 IP（可为空）
 * @author Ateng
 * @since 2026-12-31
 */
public record PortalRequestContext(
        String normalizedHost,
        String siteCode,
        String explicitLocale,
        String previewToken,
        String clientIp
) {
}
