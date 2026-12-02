package io.github.atengk.solid.common.spi.extension;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 可插拔扩展菜单归属联合识别器，依据路由路径 {@code /ext/<id>}、组件 {@code ext/<id>/}
 * 与权限标识 {@code ext:<id>:} 三前缀统一判定菜单节点归属扩展。
 *
 * @author Ateng
 * @since 2026-12-03
 */
public final class ExtensionMenuMatcher {

    private static final String PATH_PREFIX = "/ext/";
    private static final String COMPONENT_PREFIX = "ext/";
    private static final String PERMS_PREFIX = "ext:";
    private static final Pattern EXTENSION_ID_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9-]*$");

    private ExtensionMenuMatcher() {
    }

    /**
     * 从菜单节点的路由路径、前端组件路径与权限标识中提取首个匹配的扩展标识。
     *
     * @param path      菜单路由路径（可空）
     * @param component 前端视图组件路径（可空）
     * @param perms     三段式权限标识（可空）
     * @return 规范化小写扩展标识；均未命中时返回 {@code null}
     */
    public static String extractExtensionId(String path, String component, String perms) {
        String fromPath = extractFromPath(path);
        if (fromPath != null) {
            return fromPath;
        }
        String fromComponent = extractFromComponent(component);
        if (fromComponent != null) {
            return fromComponent;
        }
        return extractFromPerms(perms);
    }

    /**
     * 提取菜单节点全部命中的扩展标识集合（按路径、组件、权限顺序去重）。
     *
     * @param path      菜单路由路径（可空）
     * @param component 前端视图组件路径（可空）
     * @param perms     三段式权限标识（可空）
     * @return 规范化小写扩展标识集合；未命中时返回空集合
     */
    public static Set<String> extractExtensionIds(String path, String component, String perms) {
        Set<String> matched = new LinkedHashSet<>(4);
        addIfNotNull(matched, extractFromPath(path));
        addIfNotNull(matched, extractFromComponent(component));
        addIfNotNull(matched, extractFromPerms(perms));
        return matched.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(matched);
    }

    /**
     * 判断菜单节点是否归属指定扩展标识。
     *
     * @param extensionId 目标扩展标识
     * @param path        菜单路由路径（可空）
     * @param component   前端视图组件路径（可空）
     * @param perms       三段式权限标识（可空）
     * @return 命中返回 {@code true}
     */
    public static boolean matchesExtension(String extensionId, String path, String component, String perms) {
        String normalizedTarget = normalizeExtensionId(extensionId);
        if (normalizedTarget == null) {
            return false;
        }
        return extractExtensionIds(path, component, perms).contains(normalizedTarget);
    }

    private static String extractFromPath(String path) {
        String trimmed = trimToNull(path);
        if (trimmed == null) {
            return null;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (!lower.startsWith(PATH_PREFIX)) {
            return null;
        }
        String rest = lower.substring(PATH_PREFIX.length());
        int end = findFirstDelimiterIndex(rest, '/', '?', '#');
        String candidate = end >= 0 ? rest.substring(0, end) : rest;
        return normalizeExtensionId(candidate);
    }

    private static String extractFromComponent(String component) {
        String trimmed = trimToNull(component);
        if (trimmed == null) {
            return null;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("/")) {
            lower = lower.substring(1);
        }
        if (!lower.startsWith(COMPONENT_PREFIX)) {
            return null;
        }
        String rest = lower.substring(COMPONENT_PREFIX.length());
        int slashIdx = rest.indexOf('/');
        if (slashIdx <= 0) {
            return null;
        }
        return normalizeExtensionId(rest.substring(0, slashIdx));
    }

    private static String extractFromPerms(String perms) {
        String trimmed = trimToNull(perms);
        if (trimmed == null) {
            return null;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (!lower.startsWith(PERMS_PREFIX)) {
            return null;
        }
        String rest = lower.substring(PERMS_PREFIX.length());
        int colonIdx = rest.indexOf(':');
        if (colonIdx <= 0) {
            return null;
        }
        return normalizeExtensionId(rest.substring(0, colonIdx));
    }

    private static String normalizeExtensionId(String raw) {
        String trimmed = trimToNull(raw);
        if (trimmed == null) {
            return null;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        return EXTENSION_ID_PATTERN.matcher(lower).matches() ? lower : null;
    }

    private static int findFirstDelimiterIndex(String text, char c1, char c2, char c3) {
        int min = -1;
        for (int idx : new int[]{text.indexOf(c1), text.indexOf(c2), text.indexOf(c3)}) {
            if (idx >= 0 && (min < 0 || idx < min)) {
                min = idx;
            }
        }
        return min;
    }

    private static void addIfNotNull(Set<String> target, String value) {
        if (value != null) {
            target.add(value);
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
