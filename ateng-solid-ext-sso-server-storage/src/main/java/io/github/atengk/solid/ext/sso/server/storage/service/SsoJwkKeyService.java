package io.github.atengk.solid.ext.sso.server.storage.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.util.RsaUtil;
import io.github.atengk.boot.core.util.TransactionUtil;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoJwkPublicDTO;
import io.github.atengk.solid.ext.sso.server.api.event.SsoRuntimeSyncEvent;
import io.github.atengk.solid.ext.sso.server.api.properties.SolidExtSsoServerProperties;
import io.github.atengk.solid.ext.sso.server.api.result.ExtSsoServerResultCode;
import io.github.atengk.solid.ext.sso.server.storage.entity.ExtSsoJwkKey;
import io.github.atengk.solid.ext.sso.server.storage.mapper.ExtSsoJwkKeyMapper;
import io.github.atengk.solid.ext.sso.server.storage.support.SsoJwkInitLock;
import io.github.atengk.solid.ext.sso.server.storage.support.SsoRuntimeSyncPublisher;
import io.github.atengk.solid.ext.sso.server.storage.support.SsoStorageAccessSupport;
import io.github.atengk.solid.ext.sso.server.storage.vo.SsoJwkKeyItemVO;
import io.github.atengk.solid.ext.sso.server.storage.vo.SsoJwkOverviewVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 平台托管 RSA-2048 JWK 生命周期管理与进程内 {@code RS256} 代签服务（私钥永不出进程）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
@RequiredArgsConstructor
public class SsoJwkKeyService {

    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_RETIRED = "RETIRED_VERIFY_ONLY";
    public static final String STATUS_EXPIRED = "EXPIRED";

    private static final String ALG_RS256 = "RS256";
    private static final Base64.Encoder BASE64_URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    /**
     * 符合 RFC 7519 的独立标准 Jackson 序列化器，确保 {@code exp}/{@code iat}/{@code auth_time} 等
     * {@code NumericDate} 始终按 JSON 数值输出，避免受全局 Web {@code Long -> String} 序列化器污染。
     */
    private static final ObjectMapper JWS_OBJECT_MAPPER = new ObjectMapper();

    private final ExtSsoJwkKeyMapper jwkKeyMapper;
    private final SolidExtSsoServerProperties properties;
    private final SsoJwkInitLock jwkInitLock;
    private final SsoRuntimeSyncPublisher runtimeSyncPublisher;
    private final SsoStorageAccessSupport accessSupport;
    private final TransactionTemplate transactionTemplate;

    /**
     * 获取当前 {@code ACTIVE} 签名密钥 {@code kid}；缺省时加分布式锁幂等自生 RSA-2048 主密钥。
     *
     * @return 当前激活密钥的 RFC 7638 {@code kid}
     */
    public String getActiveKeyId() {
        return ensureActiveKey().getKid();
    }

    /**
     * 返回当前全部可用于验签的公钥参数列表（仅含 {@code ACTIVE} 与未过期 {@code RETIRED_VERIFY_ONLY}，零私钥）。
     *
     * @return 公钥 DTO 列表
     */
    public List<SsoJwkPublicDTO> listVerificationPublicJwks() {
        ensureActiveKey();
        LocalDateTime now = LocalDateTime.now();
        List<ExtSsoJwkKey> rows = jwkKeyMapper.selectList(
                Wrappers.<ExtSsoJwkKey>lambdaQuery()
                        .in(ExtSsoJwkKey::getStatus, STATUS_ACTIVE, STATUS_RETIRED)
                        .orderByDesc(ExtSsoJwkKey::getActivatedTime)
        );
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptyList();
        }
        List<SsoJwkPublicDTO> result = new ArrayList<>(rows.size());
        for (ExtSsoJwkKey row : rows) {
            if (STATUS_RETIRED.equals(row.getStatus())
                    && row.getExpireTime() != null
                    && !row.getExpireTime().isAfter(now)) {
                continue;
            }
            RSAPublicKey publicKey = (RSAPublicKey) RsaUtil.parsePublicKey(row.getPublicKeyPem());
            result.add(SsoJwkPublicDTO.builder()
                    .kid(row.getKid())
                    .alg(row.getAlg())
                    .keySize(row.getKeySize())
                    .status(row.getStatus())
                    .publicKeyPem(row.getPublicKeyPem())
                    .modulusBase64Url(RsaUtil.encodeModulusBase64Url(publicKey))
                    .exponentBase64Url(RsaUtil.encodeExponentBase64Url(publicKey))
                    .activatedTime(row.getActivatedTime())
                    .retiredTime(row.getRetiredTime())
                    .expireTime(row.getExpireTime())
                    .build());
        }
        return result.isEmpty() ? Collections.emptyList() : List.copyOf(result);
    }

    /**
     * 在当前存储进程内使用 {@code ACTIVE} RSA 私钥签发标准 Compact JWS（{@code RS256}）。
     *
     * @param header 可选附加 JWS Header 参数
     * @param claims JWT Claims 载荷
     * @return Compact JWS 字符串
     */
    public String signIdTokenJws(Map<String, Object> header, Map<String, Object> claims) {
        if (CollectionUtils.isEmpty(claims)) {
            throw new BusinessException(ExtSsoServerResultCode.JWK_SIGN_FAILED, "JWS Claims 载荷不能为空");
        }
        ExtSsoJwkKey active = ensureActiveKey();
        try {
            PrivateKey privateKey = RsaUtil.parsePrivateKey(active.getPrivateKeyPem());
            Map<String, Object> effectiveHeader = new LinkedHashMap<>();
            if (!CollectionUtils.isEmpty(header)) {
                effectiveHeader.putAll(header);
            }
            effectiveHeader.put("alg", ALG_RS256);
            effectiveHeader.put("typ", "JWT");
            effectiveHeader.put("kid", active.getKid());

            String headerPart = BASE64_URL_ENCODER.encodeToString(
                    JWS_OBJECT_MAPPER.writeValueAsBytes(effectiveHeader));
            String claimsPart = BASE64_URL_ENCODER.encodeToString(
                    JWS_OBJECT_MAPPER.writeValueAsBytes(claims));
            String signingInput = headerPart + "." + claimsPart;
            byte[] signatureBytes = RsaUtil.signSha256(signingInput.getBytes(StandardCharsets.US_ASCII), privateKey);
            return signingInput + "." + BASE64_URL_ENCODER.encodeToString(signatureBytes);
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("OIDC id_token RS256 签名失败: kid={}", active.getKid(), ex);
            throw new BusinessException(ExtSsoServerResultCode.JWK_SIGN_FAILED, "RS256 签名执行失败", ex);
        }
    }

    /**
     * 返回管理台 Discovery 端点摘要、密钥列表与只读 JWKS 公钥集（零私钥）。
     *
     * @return 密钥与端点只读总览
     */
    public SsoJwkOverviewVO getKeysOverview() {
        List<SsoJwkPublicDTO> verificationKeys = listVerificationPublicJwks();
        List<ExtSsoJwkKey> allKeys = jwkKeyMapper.selectList(
                Wrappers.<ExtSsoJwkKey>lambdaQuery()
                        .orderByDesc(ExtSsoJwkKey::getActivatedTime)
        );
        List<SsoJwkKeyItemVO> keyItems = CollectionUtils.isEmpty(allKeys)
                ? Collections.emptyList()
                : allKeys.stream().map(SsoJwkKeyService::toKeyItemVO).toList();

        List<Map<String, Object>> publicJwks = verificationKeys.stream()
                .map(k -> {
                    Map<String, Object> jwk = new LinkedHashMap<>(6);
                    jwk.put("kty", RsaUtil.JWK_KTY_RSA);
                    jwk.put("use", RsaUtil.JWK_USE_SIG);
                    jwk.put("alg", k.getAlg());
                    jwk.put("kid", k.getKid());
                    jwk.put("n", k.getModulusBase64Url());
                    jwk.put("e", k.getExponentBase64Url());
                    return jwk;
                })
                .toList();

        String issuer = properties.resolveTrimmedIssuer();
        String base = issuer != null ? issuer : "";
        Map<String, String> endpoints = new LinkedHashMap<>(7);
        endpoints.put("discovery", base + "/.well-known/openid-configuration");
        endpoints.put("jwks", base + "/.well-known/jwks.json");
        endpoints.put("authorize", base + "/oauth2/authorize");
        endpoints.put("token", base + "/oauth2/token");
        endpoints.put("userinfo", base + "/oauth2/userinfo");
        endpoints.put("revoke", base + "/oauth2/revoke");
        endpoints.put("logout", base + "/oauth2/logout");

        return SsoJwkOverviewVO.builder()
                .issuer(issuer)
                .endpoints(endpoints)
                .keys(keyItems)
                .publicJwks(publicJwks)
                .build();
    }

    /**
     * 平台管理员手动轮换主签名密钥：旧 {@code ACTIVE} 转入宽限验签态，新生成 RSA-2048 密钥成为唯一 {@code ACTIVE}。
     *
     * @return 新激活密钥元信息（零私钥）
     */
    public SsoJwkKeyItemVO rotateKey() {
        accessSupport.requirePlatformAdmin();
        ExtSsoJwkKey created = transactionTemplate.execute(status -> {
            LocalDateTime now = LocalDateTime.now();
            LocalDateTime graceExpire = now.plus(properties.getJwkRetireGraceDuration());
            jwkKeyMapper.update(
                    new ExtSsoJwkKey(),
                    Wrappers.<ExtSsoJwkKey>lambdaUpdate()
                            .eq(ExtSsoJwkKey::getStatus, STATUS_ACTIVE)
                            .set(ExtSsoJwkKey::getStatus, STATUS_RETIRED)
                            .set(ExtSsoJwkKey::getRetiredTime, now)
                            .set(ExtSsoJwkKey::getExpireTime, graceExpire)
            );
            ExtSsoJwkKey next = generateAndInsertActiveKey(now);
            TransactionUtil.executeAfterCommit(() -> runtimeSyncPublisher.publish(SsoRuntimeSyncEvent.jwkEvict()));
            return next;
        });
        return toKeyItemVO(created);
    }

    /**
     * 平台管理员提前退役处于 {@code RETIRED_VERIFY_ONLY} 宽限态的旧签名密钥。
     *
     * @param id 密钥记录主键
     * @return 更新后的密钥元信息（零私钥）
     */
    public SsoJwkKeyItemVO expireRetiredKey(Long id) {
        accessSupport.requirePlatformAdmin();
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtSsoServerResultCode.JWK_KEY_NOT_FOUND);
        }
        ExtSsoJwkKey updated = transactionTemplate.execute(status -> {
            ExtSsoJwkKey existing = jwkKeyMapper.selectById(id);
            if (existing == null) {
                throw new BusinessException(ExtSsoServerResultCode.JWK_KEY_NOT_FOUND);
            }
            if (!STATUS_RETIRED.equals(existing.getStatus())) {
                throw new BusinessException(ExtSsoServerResultCode.JWK_KEY_STATE_INVALID);
            }
            LocalDateTime now = LocalDateTime.now();
            jwkKeyMapper.update(
                    new ExtSsoJwkKey(),
                    Wrappers.<ExtSsoJwkKey>lambdaUpdate()
                            .eq(ExtSsoJwkKey::getId, id)
                            .set(ExtSsoJwkKey::getStatus, STATUS_EXPIRED)
                            .set(ExtSsoJwkKey::getExpireTime, now)
            );
            existing.setStatus(STATUS_EXPIRED);
            existing.setExpireTime(now);
            TransactionUtil.executeAfterCommit(() -> runtimeSyncPublisher.publish(SsoRuntimeSyncEvent.jwkEvict()));
            return existing;
        });
        return toKeyItemVO(updated);
    }

    private ExtSsoJwkKey ensureActiveKey() {
        ExtSsoJwkKey existing = findActiveKey();
        if (existing != null) {
            return existing;
        }
        return jwkInitLock.executeWithLock(() -> {
            ExtSsoJwkKey doubleChecked = findActiveKey();
            if (doubleChecked != null) {
                return doubleChecked;
            }
            ExtSsoJwkKey created = generateAndInsertActiveKey(LocalDateTime.now());
            runtimeSyncPublisher.publish(SsoRuntimeSyncEvent.jwkEvict());
            return created;
        });
    }

    private ExtSsoJwkKey findActiveKey() {
        return jwkKeyMapper.selectOne(
                Wrappers.<ExtSsoJwkKey>lambdaQuery()
                        .eq(ExtSsoJwkKey::getStatus, STATUS_ACTIVE)
                        .orderByDesc(ExtSsoJwkKey::getActivatedTime)
                        .last("LIMIT 1")
        );
    }

    private ExtSsoJwkKey generateAndInsertActiveKey(LocalDateTime now) {
        KeyPair keyPair = RsaUtil.generateKeyPair(RsaUtil.DEFAULT_KEY_SIZE);
        RSAPublicKey publicKey = (RSAPublicKey) keyPair.getPublic();
        String kid = RsaUtil.computeJwkThumbprint(publicKey);

        ExtSsoJwkKey entity = new ExtSsoJwkKey();
        entity.setKid(kid);
        entity.setAlg(ALG_RS256);
        entity.setKeySize(RsaUtil.DEFAULT_KEY_SIZE);
        entity.setPublicKeyPem(RsaUtil.encodePublicKeyToPem(publicKey));
        entity.setPrivateKeyPem(RsaUtil.encodePrivateKeyToPem(keyPair.getPrivate()));
        entity.setStatus(STATUS_ACTIVE);
        entity.setActivatedTime(now);
        jwkKeyMapper.insert(entity);
        log.info("已生成并持久化平台托管 RSA-2048 签名密钥: kid={}", kid);
        return entity;
    }

    private static SsoJwkKeyItemVO toKeyItemVO(ExtSsoJwkKey entity) {
        return SsoJwkKeyItemVO.builder()
                .id(entity.getId())
                .kid(entity.getKid())
                .alg(entity.getAlg())
                .keySize(entity.getKeySize())
                .status(entity.getStatus())
                .activatedTime(entity.getActivatedTime())
                .retiredTime(entity.getRetiredTime())
                .expireTime(entity.getExpireTime())
                .build();
    }
}
