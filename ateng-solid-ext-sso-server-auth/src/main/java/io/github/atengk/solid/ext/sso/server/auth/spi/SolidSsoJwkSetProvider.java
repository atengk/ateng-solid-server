package io.github.atengk.solid.ext.sso.server.auth.spi;

import io.github.atengk.boot.core.util.RsaUtil;
import io.github.atengk.boot.oauth2.server.enums.OAuth2KeyStatus;
import io.github.atengk.boot.oauth2.server.model.OAuth2SigningKey;
import io.github.atengk.boot.oauth2.server.spi.OAuth2JwkSetProvider;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoJwkPublicDTO;
import io.github.atengk.solid.ext.sso.server.auth.cache.SsoAuthRuntimeCache;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.security.PublicKey;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 零私钥 {@link OAuth2JwkSetProvider} 适配器，仅向协议端点暴露 {@code ACTIVE} 与未过期宽限验签公钥参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@RequiredArgsConstructor
public class SolidSsoJwkSetProvider implements OAuth2JwkSetProvider {

    private static final String STATUS_ACTIVE = "ACTIVE";
    private static final String STATUS_RETIRED = "RETIRED_VERIFY_ONLY";

    private final SsoAuthRuntimeCache runtimeCache;

    @Override
    public List<Map<String, Object>> getPublicJwks() {
        List<SsoJwkPublicDTO> keys = runtimeCache.getPublicJwks(false);
        if (CollectionUtils.isEmpty(keys)) {
            return Collections.emptyList();
        }
        List<Map<String, Object>> result = new ArrayList<>(keys.size());
        for (SsoJwkPublicDTO key : keys) {
            if (key == null || !StringUtils.hasText(key.getKid())) {
                continue;
            }
            Map<String, Object> jwk = new LinkedHashMap<>(6);
            jwk.put("kty", RsaUtil.JWK_KTY_RSA);
            jwk.put("use", RsaUtil.JWK_USE_SIG);
            jwk.put("alg", key.getAlg());
            jwk.put("kid", key.getKid());
            jwk.put("n", key.getModulusBase64Url());
            jwk.put("e", key.getExponentBase64Url());
            result.add(jwk);
        }
        return result.isEmpty() ? Collections.emptyList() : List.copyOf(result);
    }

    @Override
    public OAuth2SigningKey findVerificationKey(String kid) {
        if (!StringUtils.hasText(kid)) {
            return null;
        }
        String targetKid = kid.trim();
        OAuth2SigningKey found = findInList(runtimeCache.getPublicJwks(false), targetKid);
        if (found != null) {
            return found;
        }
        return findInList(runtimeCache.getPublicJwks(true), targetKid);
    }

    @Override
    public List<OAuth2SigningKey> getVerificationKeys() {
        List<SsoJwkPublicDTO> keys = runtimeCache.getPublicJwks(false);
        if (CollectionUtils.isEmpty(keys)) {
            return Collections.emptyList();
        }
        List<OAuth2SigningKey> result = new ArrayList<>(keys.size());
        for (SsoJwkPublicDTO dto : keys) {
            OAuth2SigningKey converted = toVerificationKey(dto);
            if (converted != null) {
                result.add(converted);
            }
        }
        return result.isEmpty() ? Collections.emptyList() : List.copyOf(result);
    }

    private static OAuth2SigningKey findInList(List<SsoJwkPublicDTO> list, String targetKid) {
        if (CollectionUtils.isEmpty(list)) {
            return null;
        }
        for (SsoJwkPublicDTO dto : list) {
            if (dto != null && targetKid.equals(dto.getKid())) {
                return toVerificationKey(dto);
            }
        }
        return null;
    }

    private static OAuth2SigningKey toVerificationKey(SsoJwkPublicDTO dto) {
        if (dto == null || !StringUtils.hasText(dto.getPublicKeyPem())) {
            return null;
        }
        OAuth2KeyStatus status;
        if (STATUS_ACTIVE.equals(dto.getStatus())) {
            status = OAuth2KeyStatus.ACTIVE;
        } else if (STATUS_RETIRED.equals(dto.getStatus())) {
            status = OAuth2KeyStatus.RETIRED_VERIFY_ONLY;
        } else {
            return null;
        }
        PublicKey publicKey = RsaUtil.parsePublicKey(dto.getPublicKeyPem());
        return OAuth2SigningKey.verificationOnly(dto.getKid(), dto.getAlg(), status, publicKey);
    }
}
