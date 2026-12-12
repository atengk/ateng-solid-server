package io.github.atengk.solid.ext.open.platform.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.spi.open.OpenPlatformScopeDefinition;
import io.github.atengk.solid.common.spi.open.OpenPlatformScopeDescriptor;
import io.github.atengk.solid.common.spi.open.OpenWebhookEventDefinition;
import io.github.atengk.solid.common.spi.open.OpenWebhookEventDescriptor;
import io.github.atengk.solid.ext.open.platform.enums.ExtOpenPlatformResultCode;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 开放平台 Scope 与 Webhook 事件目录聚合注册中心，动态汇总全容器各模块声明的 SPI 目录条目。
 *
 * @author Ateng
 * @since 2026-12-12
 */
public class OpenPlatformScopeRegistry {

    private final ObjectProvider<List<OpenPlatformScopeDescriptor>> scopeDescriptorsProvider;
    private final ObjectProvider<List<OpenWebhookEventDescriptor>> eventDescriptorsProvider;

    public OpenPlatformScopeRegistry(
            ObjectProvider<List<OpenPlatformScopeDescriptor>> scopeDescriptorsProvider,
            ObjectProvider<List<OpenWebhookEventDescriptor>> eventDescriptorsProvider
    ) {
        this.scopeDescriptorsProvider = scopeDescriptorsProvider;
        this.eventDescriptorsProvider = eventDescriptorsProvider;
    }

    /**
     * 聚合容器内全部 {@link OpenPlatformScopeDescriptor} Bean 声明的可用 Scope 目录。
     *
     * @return 去重且按分组及编码稳定排序的 Scope 列表（无条目时返回空集合）
     */
    public List<OpenPlatformScopeDefinition> listScopes() {
        List<OpenPlatformScopeDescriptor> descriptors = scopeDescriptorsProvider.getIfAvailable(Collections::emptyList);
        if (CollectionUtils.isEmpty(descriptors)) {
            return Collections.emptyList();
        }
        Map<String, OpenPlatformScopeDefinition> uniqueByCode = new LinkedHashMap<>();
        for (OpenPlatformScopeDescriptor descriptor : descriptors) {
            if (descriptor == null) {
                continue;
            }
            List<OpenPlatformScopeDefinition> items = descriptor.getScopes();
            if (CollectionUtils.isEmpty(items)) {
                continue;
            }
            for (OpenPlatformScopeDefinition item : items) {
                if (item != null && StringUtils.hasText(item.scope())) {
                    uniqueByCode.putIfAbsent(item.scope().trim(), item);
                }
            }
        }
        if (uniqueByCode.isEmpty()) {
            return Collections.emptyList();
        }
        return uniqueByCode.values().stream()
                .sorted(Comparator
                        .comparing(OpenPlatformScopeDefinition::group, Comparator.nullsLast(String::compareTo))
                        .thenComparing(OpenPlatformScopeDefinition::scope))
                .toList();
    }

    /**
     * 提取当前所有合法注册的 Scope 编码集合。
     *
     * @return 不可变 Scope 编码集合
     */
    public Set<String> getValidScopeCodes() {
        List<OpenPlatformScopeDefinition> definitions = listScopes();
        if (definitions.isEmpty()) {
            return Collections.emptySet();
        }
        return definitions.stream()
                .map(OpenPlatformScopeDefinition::scope)
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * 校验待授权的 Scope 列表非空且全部命中已注册目录。
     *
     * @param scopes 待校验 Scope 集合
     * @return 规范化且去重后的 Scope 列表
     */
    public List<String> validateScopes(Collection<String> scopes) {
        List<String> normalized = OpenPlatformContextSupport.normalizeStringList(scopes);
        if (normalized.isEmpty()) {
            throw new BusinessException(
                    ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID,
                    "至少需要授权一个开放平台 API Scope"
            );
        }
        Set<String> validCodes = getValidScopeCodes();
        for (String scope : normalized) {
            if (!validCodes.contains(scope)) {
                throw new BusinessException(
                        ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID,
                        "包含未在 Scope 目录注册的权限编码: " + scope
                );
            }
        }
        return normalized;
    }

    /**
     * 聚合容器内全部 {@link OpenWebhookEventDescriptor} Bean 声明的可订阅事件目录。
     *
     * @return 去重且稳定排序的事件定义列表（无条目时返回空集合）
     */
    public List<OpenWebhookEventDefinition> listEventDefinitions() {
        List<OpenWebhookEventDescriptor> descriptors = eventDescriptorsProvider.getIfAvailable(Collections::emptyList);
        if (CollectionUtils.isEmpty(descriptors)) {
            return Collections.emptyList();
        }
        Map<String, OpenWebhookEventDefinition> uniqueByType = new LinkedHashMap<>();
        for (OpenWebhookEventDescriptor descriptor : descriptors) {
            if (descriptor == null) {
                continue;
            }
            List<OpenWebhookEventDefinition> items = descriptor.getEventDefinitions();
            if (CollectionUtils.isEmpty(items)) {
                continue;
            }
            for (OpenWebhookEventDefinition item : items) {
                if (item != null && StringUtils.hasText(item.eventType())) {
                    uniqueByType.putIfAbsent(item.eventType().trim(), item);
                }
            }
        }
        if (uniqueByType.isEmpty()) {
            return Collections.emptyList();
        }
        return uniqueByType.values().stream()
                .sorted(Comparator
                        .comparing(OpenWebhookEventDefinition::group, Comparator.nullsLast(String::compareTo))
                        .thenComparing(OpenWebhookEventDefinition::eventType))
                .toList();
    }

    /**
     * 提取当前所有合法注册的 Webhook 事件类型编码集合。
     *
     * @return 不可变事件编码集合
     */
    public Set<String> getValidEventTypes() {
        List<OpenWebhookEventDefinition> definitions = listEventDefinitions();
        if (definitions.isEmpty()) {
            return Collections.emptySet();
        }
        return definitions.stream()
                .map(OpenWebhookEventDefinition::eventType)
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * 校验待订阅的事件类型列表非空且全部命中已注册事件目录。
     *
     * @param eventTypes 待校验事件类型编码集合
     * @return 规范化且去重后的事件类型列表
     */
    public List<String> validateEventTypes(Collection<String> eventTypes) {
        List<String> normalized = OpenPlatformContextSupport.normalizeStringList(eventTypes);
        if (normalized.isEmpty()) {
            throw new BusinessException(
                    ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID,
                    "至少需要订阅一个出站 Webhook 事件类型"
            );
        }
        Set<String> validTypes = getValidEventTypes();
        for (String eventType : normalized) {
            if (!validTypes.contains(eventType)) {
                throw new BusinessException(
                        ExtOpenPlatformResultCode.OPEN_CONFIG_PARAM_INVALID,
                        "包含未在事件目录注册的事件编码: " + eventType
                );
            }
        }
        return normalized;
    }
}
