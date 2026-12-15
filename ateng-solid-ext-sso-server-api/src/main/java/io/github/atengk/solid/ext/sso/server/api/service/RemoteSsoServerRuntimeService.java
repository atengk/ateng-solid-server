package io.github.atengk.solid.ext.sso.server.api.service;

import io.github.atengk.solid.ext.sso.server.api.dto.SsoClientRuntimeDTO;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoConsentRuntimeDTO;
import io.github.atengk.solid.ext.sso.server.api.dto.SsoJwkPublicDTO;

import java.util.List;
import java.util.Map;

/**
 * 企业统一身份源零私钥跨服运行时契约。
 * <p>
 * 全部 RSA 私钥 PEM 与客户端密钥哈希均严格保留在 {@code ext-sso-server-storage} 进程内，
 * 本契约仅暴露公开元数据、公钥 JWKS、授权同意操作以及委托代签/恒定时间慢哈希核验能力。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
public interface RemoteSsoServerRuntimeService {

    /**
     * 按全局唯一 {@code client_id} 加载零密钥客户端公开元数据。
     *
     * @param clientId 客户端业务标识
     * @return 公开元数据；不存在或已软删时返回 {@code null}
     */
    SsoClientRuntimeDTO getClientByClientId(String clientId);

    /**
     * 在存储切片进程内以 PBKDF2 慢哈希恒定时间核验主密钥或未过期副密钥。
     *
     * @param clientId  客户端业务标识
     * @param rawSecret 待核验的原始客户端密钥
     * @return 核验通过返回 {@code true}；客户端不存在、停用、为公开类型或密钥不匹配时返回 {@code false}
     */
    boolean verifyClientSecret(String clientId, String rawSecret);

    /**
     * 查询全部启用中客户端的规范化 {@code allowed_origins} 并集（供 Redis Set 缺失时懒重建）。
     *
     * @return 去重后的 Origin 集合（无数据时返回空集合）
     */
    List<String> listAllEnabledAllowedOrigins();

    /**
     * 查询当前有效的 JWKS 公钥列表（仅包含 {@code ACTIVE} 与未过期 {@code RETIRED_VERIFY_ONLY} 公钥参数）。
     *
     * @return 公钥清单（无数据时返回空集合，绝不含私钥）
     */
    List<SsoJwkPublicDTO> listVerificationPublicJwks();

    /**
     * 获取当前 {@code ACTIVE} 签名密钥 {@code kid}（缺失时由存储切片加分布式锁幂等自生 RSA-2048 密钥）。
     *
     * @return 当前激活密钥的 RFC 7638 {@code kid}
     */
    String getActiveKeyId();

    /**
     * 在存储切片进程内委托 RSA 私钥签发 Compact JWS（{@code RS256}），私钥永不出库且不跨服传输。
     *
     * @param header 可选附加 JWS Header 参数
     * @param claims JWT Claims 载荷映射
     * @return Compact JWS 字符串
     */
    String signIdTokenJws(Map<String, Object> header, Map<String, Object> claims);

    /**
     * 查询指定归属租户用户在目标客户端下的历史授权同意记录。
     *
     * @param ownerTenantId 用户真实归属租户主键
     * @param userId        用户主键
     * @param clientId      客户端业务标识
     * @return 授权同意记录；未授权时返回 {@code null}
     */
    SsoConsentRuntimeDTO findConsent(Long ownerTenantId, Long userId, String clientId);

    /**
     * 增量并集合并保存用户对目标客户端的授权同意范围（绝不覆盖既有已同意 Scope）。
     *
     * @param ownerTenantId  用户真实归属租户主键
     * @param userId         用户主键
     * @param clientId       客户端业务标识
     * @param approvedScopes 本次确认批准的 Scope 集合
     */
    void saveMergedConsent(Long ownerTenantId, Long userId, String clientId, List<String> approvedScopes);

    /**
     * 物理撤销指定用户对目标客户端的授权同意记录并触发令牌家族级联吊销广播。
     *
     * @param ownerTenantId 用户真实归属租户主键
     * @param userId        用户主键
     * @param clientId      客户端业务标识
     */
    void revokeConsent(Long ownerTenantId, Long userId, String clientId);
}
