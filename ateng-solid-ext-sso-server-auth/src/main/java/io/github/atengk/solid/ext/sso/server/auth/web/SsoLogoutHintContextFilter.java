package io.github.atengk.solid.ext.sso.server.auth.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * {@code /oauth2/logout} 线程上下文标志过滤器：记录当前 RP-Initiated Logout 请求是否携带非空 {@code id_token_hint}，
 * 供 {@code SsoOAuth2LogoutEventListener} 在 RS256 验签通过后精确判定是否联动注销主会话（避免无 hint 误踢）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class SsoLogoutHintContextFilter extends OncePerRequestFilter {

    private static final String PARAM_ID_TOKEN_HINT = "id_token_hint";
    private static final ThreadLocal<Boolean> HAS_ID_TOKEN_HINT = ThreadLocal.withInitial(() -> Boolean.FALSE);

    /**
     * 判断当前线程处理的登出请求是否携带了非空 {@code id_token_hint}。
     *
     * @return 携带返回 {@code true}
     */
    public static boolean hasIdTokenHintInCurrentRequest() {
        return Boolean.TRUE.equals(HAS_ID_TOKEN_HINT.get());
    }

    /**
     * 在显式上下文标志下执行回调（供单元测试直接验证事件监听行为）。
     *
     * @param hasHint 是否标记携带 {@code id_token_hint}
     * @param action  待执行动作
     */
    public static void runWithIdTokenHintFlag(boolean hasHint, Runnable action) {
        Boolean previous = HAS_ID_TOKEN_HINT.get();
        HAS_ID_TOKEN_HINT.set(hasHint);
        try {
            action.run();
        } finally {
            HAS_ID_TOKEN_HINT.set(previous);
        }
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        HttpServletRequest downstream = request;
        boolean hasHint = StringUtils.hasText(request.getParameter(PARAM_ID_TOKEN_HINT));
        if (!hasHint) {
            ReplayableFormRequestWrapper wrapper = ReplayableFormRequestWrapper.wrapIfNeeded(request);
            if (wrapper != null) {
                downstream = wrapper;
                hasHint = StringUtils.hasText(wrapper.getFormParam(PARAM_ID_TOKEN_HINT));
            }
        }
        HAS_ID_TOKEN_HINT.set(hasHint);
        try {
            filterChain.doFilter(downstream, response);
        } finally {
            HAS_ID_TOKEN_HINT.remove();
        }
    }
}
