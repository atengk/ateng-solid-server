package io.github.atengk.solid.system.api.support;

import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.system.api.dto.ExtensionDescriptorDTO;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 扩展描述符集合标准化转换工具，统一处理标识小写归一、格式校验、重复校验与登录前元数据防御性拷贝。
 *
 * @author Ateng
 * @since 2026-12-03
 */
public final class ExtensionDescriptorSupport {

    private static final Pattern EXTENSION_ID_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9-]*$");

    private ExtensionDescriptorSupport() {
    }

    /**
     * 将容器中收集到的 {@link SolidExtensionDescriptor} 迭代集合转换为不可变、无重复的契约对象列表。
     *
     * @param descriptors 扩展描述符集合（可为空）
     * @return 标准化契约对象列表；无元素时返回空集合
     * @throws IllegalStateException 存在空标识或重复 {@code extensionId} 时抛出
     */
    public static List<ExtensionDescriptorDTO> toDescriptorList(Iterable<? extends SolidExtensionDescriptor> descriptors) {
        if (descriptors == null) {
            return Collections.emptyList();
        }
        Map<String, ExtensionDescriptorDTO> collected = new LinkedHashMap<>();
        for (SolidExtensionDescriptor descriptor : descriptors) {
            if (descriptor == null) {
                continue;
            }
            String extensionId = normalizeRequiredExtensionId(descriptor.getExtensionId());
            boolean exposeBeforeLogin = descriptor.exposeBeforeLogin();
            Map<String, Object> metadata = copyMetadata(exposeBeforeLogin, descriptor.getBeforeLoginMetadata());
            ExtensionDescriptorDTO dto = ExtensionDescriptorDTO.builder()
                    .extensionId(extensionId)
                    .exposeBeforeLogin(exposeBeforeLogin)
                    .beforeLoginMetadata(metadata)
                    .monolithOnlyForFrontend(descriptor.isMonolithOnlyForFrontend())
                    .tenantPackageGated(descriptor.isTenantPackageGated())
                    .build();
            ExtensionDescriptorDTO previous = collected.putIfAbsent(extensionId, dto);
            if (previous != null) {
                throw new IllegalStateException("检测到重复注册的 SolidExtensionDescriptor: " + extensionId);
            }
        }
        return collected.isEmpty() ? Collections.emptyList() : List.copyOf(collected.values());
    }

    /**
     * 规范化扩展标识列表（忽略空元素与空白字符串，统一 trim 小写并保序去重）。
     *
     * @param rawIds 原始扩展标识列表（可为空）
     * @return 不可变且无重复的规范化扩展标识列表；无有效元素时返回空集合
     */
    public static List<String> normalizeExtensionIds(List<String> rawIds) {
        if (rawIds == null || rawIds.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> unique = new LinkedHashSet<>(rawIds.size());
        for (String rawId : rawIds) {
            if (rawId == null) {
                continue;
            }
            String trimmed = rawId.trim();
            if (!trimmed.isEmpty()) {
                unique.add(trimmed.toLowerCase(Locale.ROOT));
            }
        }
        return unique.isEmpty() ? Collections.emptyList() : List.copyOf(unique);
    }

    private static String normalizeRequiredExtensionId(String rawExtensionId) {
        if (rawExtensionId == null || rawExtensionId.trim().isEmpty()) {
            throw new IllegalStateException("SolidExtensionDescriptor 的 extensionId 不能为空");
        }
        String normalized = rawExtensionId.trim().toLowerCase(Locale.ROOT);
        if (!EXTENSION_ID_PATTERN.matcher(normalized).matches()) {
            throw new IllegalStateException("SolidExtensionDescriptor 的 extensionId 格式不合法: " + rawExtensionId);
        }
        return normalized;
    }

    private static Map<String, Object> copyMetadata(boolean exposeBeforeLogin, Map<String, Object> rawMetadata) {
        if (!exposeBeforeLogin || rawMetadata == null || rawMetadata.isEmpty()) {
            return Collections.emptyMap();
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(rawMetadata));
    }
}
