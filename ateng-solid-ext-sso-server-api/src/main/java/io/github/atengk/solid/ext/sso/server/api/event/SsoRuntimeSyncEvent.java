package io.github.atengk.solid.ext.sso.server.api.event;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 统一身份源跨节点 Redis Pub/Sub 热同步事件载荷（频道：{@code solid:ext:sso-server:runtime-sync}）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SsoRuntimeSyncEvent implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 淘汰单个客户端公开元数据本地短缓存
     */
    public static final String CLIENT_EVICT = "CLIENT_EVICT";

    /**
     * 淘汰并吊销被停用或删除客户端的全部活跃令牌家族
     */
    public static final String CLIENT_REVOKE = "CLIENT_REVOKE";

    /**
     * 淘汰 JWKS 公钥本地短缓存
     */
    public static final String JWK_EVICT = "JWK_EVICT";

    /**
     * 刷新网关及单体路径级 CORS 动态来源缓存
     */
    public static final String CORS_REFRESH = "CORS_REFRESH";

    /**
     * 吊销指定归属租户用户在全部客户端下的活跃令牌家族
     */
    public static final String SUBJECT_REVOKE = "SUBJECT_REVOKE";

    /**
     * 撤销指定用户对目标客户端的授权并级联吊销活跃令牌家族
     */
    public static final String CONSENT_REVOKE = "CONSENT_REVOKE";

    private String type;
    private String clientId;
    private Long tenantId;
    private Long userId;

    /**
     * 构造客户端元数据驱逐事件。
     *
     * @param clientId 客户端标识
     * @return 同步事件
     */
    public static SsoRuntimeSyncEvent clientEvict(String clientId) {
        return SsoRuntimeSyncEvent.builder().type(CLIENT_EVICT).clientId(clientId).build();
    }

    /**
     * 构造客户端停用/删除驱逐与级联吊销事件。
     *
     * @param clientId 客户端标识
     * @return 同步事件
     */
    public static SsoRuntimeSyncEvent clientRevoke(String clientId) {
        return SsoRuntimeSyncEvent.builder().type(CLIENT_REVOKE).clientId(clientId).build();
    }

    /**
     * 构造 JWK 公钥环刷新事件。
     *
     * @return 同步事件
     */
    public static SsoRuntimeSyncEvent jwkEvict() {
        return SsoRuntimeSyncEvent.builder().type(JWK_EVICT).build();
    }

    /**
     * 构造 CORS 来源投影刷新事件。
     *
     * @return 同步事件
     */
    public static SsoRuntimeSyncEvent corsRefresh() {
        return SsoRuntimeSyncEvent.builder().type(CORS_REFRESH).build();
    }

    /**
     * 构造主体级全客户端令牌家族吊销事件。
     *
     * @param ownerTenantId 归属租户主键
     * @param userId        用户主键
     * @return 同步事件
     */
    public static SsoRuntimeSyncEvent subjectRevoke(Long ownerTenantId, Long userId) {
        return SsoRuntimeSyncEvent.builder()
                .type(SUBJECT_REVOKE)
                .tenantId(ownerTenantId)
                .userId(userId)
                .build();
    }

    /**
     * 构造指定用户对目标客户端撤权与级联吊销事件。
     *
     * @param ownerTenantId 归属租户主键
     * @param userId        用户主键
     * @param clientId      客户端标识
     * @return 同步事件
     */
    public static SsoRuntimeSyncEvent consentRevoke(Long ownerTenantId, Long userId, String clientId) {
        return SsoRuntimeSyncEvent.builder()
                .type(CONSENT_REVOKE)
                .tenantId(ownerTenantId)
                .userId(userId)
                .clientId(clientId)
                .build();
    }
}
