package io.github.atengk.solid.ext.sso.server.auth.spi;

import io.github.atengk.boot.oauth2.server.spi.OAuth2JwsSigner;
import io.github.atengk.solid.ext.sso.server.auth.cache.SsoAuthRuntimeCache;
import lombok.RequiredArgsConstructor;

import java.util.Map;

/**
 * 零私钥远程代签 {@link OAuth2JwsSigner} 适配器；RSA 私钥始终锁定于 {@code ext-sso-server-storage} 进程内。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class SolidSsoJwsSigner implements OAuth2JwsSigner {

    private static final String ALG_RS256 = "RS256";

    private final SsoAuthRuntimeCache runtimeCache;

    @Override
    public String sign(Map<String, Object> header, Map<String, Object> claims) {
        return runtimeCache.requireRuntimeService().signIdTokenJws(header, claims);
    }

    @Override
    public String getActiveKeyId() {
        return runtimeCache.requireRuntimeService().getActiveKeyId();
    }

    @Override
    public String getAlgorithm() {
        return ALG_RS256;
    }
}
