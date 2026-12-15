package io.github.atengk.solid.ext.sso.server.storage.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.ext.sso.server.api.event.SsoRuntimeSyncEvent;
import io.github.atengk.solid.ext.sso.server.storage.entity.ExtSsoClient;
import io.github.atengk.solid.ext.sso.server.storage.mapper.ExtSsoClientMapper;
import io.github.atengk.solid.ext.sso.server.storage.support.SsoClientValidationSupport;
import io.github.atengk.solid.ext.sso.server.storage.support.SsoRuntimeSyncPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.util.CollectionUtils;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 启用中客户端 {@code allowed_origins} 并集 Redis Set 投影器，兼顾启动预热与变更原子刷新。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Slf4j
@RequiredArgsConstructor
public class SsoCorsOriginsProjector implements SmartInitializingSingleton {

    private final ExtSsoClientMapper clientMapper;
    private final SsoRuntimeSyncPublisher runtimeSyncPublisher;

    @Override
    public void afterSingletonsInstantiated() {
        try {
            refreshCorsOriginsProjection(false);
        } catch (Exception ex) {
            log.warn("启动预热 SSO CORS 来源 Redis Set 投影失败（读取端将自动懒重建）", ex);
        }
    }

    /**
     * 汇总全库全部启用且未软删客户端的规范化 {@code allowed_origins} 并集。
     *
     * @return 去重后的 Origin 列表（无数据时返回空集合）
     */
    public List<String> listAllEnabledAllowedOrigins() {
        List<ExtSsoClient> clients = TenantContextHolder.runWithoutTenant(() -> clientMapper.selectList(
                Wrappers.<ExtSsoClient>lambdaQuery()
                        .select(ExtSsoClient::getAllowedOriginsJson)
                        .eq(ExtSsoClient::getStatus, CommonStatusEnum.NORMAL.getCode())
        ));
        if (CollectionUtils.isEmpty(clients)) {
            return Collections.emptyList();
        }
        Set<String> origins = new LinkedHashSet<>();
        for (ExtSsoClient client : clients) {
            if (client != null) {
                origins.addAll(SsoClientValidationSupport.fromJsonArray(client.getAllowedOriginsJson()));
            }
        }
        return origins.isEmpty() ? Collections.emptyList() : List.copyOf(origins);
    }

    /**
     * 原子重建 Redis Set 来源投影，并按需发布 {@code CORS_REFRESH} 通知各节点淘汰本地短缓存。
     *
     * @param broadcastRefresh 是否同时广播 {@code CORS_REFRESH} 事件
     */
    public void refreshCorsOriginsProjection(boolean broadcastRefresh) {
        List<String> origins = listAllEnabledAllowedOrigins();
        runtimeSyncPublisher.replaceCorsOrigins(origins);
        if (broadcastRefresh) {
            runtimeSyncPublisher.publish(SsoRuntimeSyncEvent.corsRefresh());
        }
    }
}
