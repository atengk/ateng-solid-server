package io.github.atengk.solid.system.support;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.spi.extension.ExtensionMenuMatcher;
import io.github.atengk.solid.common.spi.extension.SolidExtensionDescriptor;
import io.github.atengk.solid.system.api.dto.ExtensionDescriptorDTO;
import io.github.atengk.solid.system.api.enums.MenuTypeEnum;
import io.github.atengk.solid.system.api.support.ExtensionDescriptorSupport;
import io.github.atengk.solid.system.entity.SysMenu;
import io.github.atengk.solid.system.mapper.SysMenuMapper;
import io.github.atengk.solid.system.vo.MenuTreeVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 可插拔扩展菜单三前缀隐藏裁决、空目录递归裁剪及停用扩展历史授权保留协同支撑组件，
 * 为动态路由、按钮权限、管理/授权树与套餐角色写路径提供单一真相源判断。
 *
 * @author Ateng
 * @since 2026-12-03
 */
@Component
@RequiredArgsConstructor
public class ExtensionMenuSupport {

    private final ObjectProvider<SolidExtensionDescriptor> extensionDescriptorsProvider;
    private final SysMenuMapper sysMenuMapper;

    /**
     * 收集当前容器中全部已启用可插拔扩展的规范化唯一标识集合。
     *
     * @return 已启用扩展标识只读集合；无扩展注册时返回空集合
     */
    public Set<String> getEnabledExtensionIds() {
        Iterator<SolidExtensionDescriptor> iterator = extensionDescriptorsProvider != null
                ? extensionDescriptorsProvider.iterator()
                : null;
        if (iterator == null || !iterator.hasNext()) {
            return Collections.emptySet();
        }
        List<ExtensionDescriptorDTO> descriptors = ExtensionDescriptorSupport.toDescriptorList(() -> iterator);
        if (descriptors.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> enabledIds = new LinkedHashSet<>(descriptors.size());
        for (ExtensionDescriptorDTO descriptor : descriptors) {
            if (descriptor != null && descriptor.getExtensionId() != null) {
                enabledIds.add(descriptor.getExtensionId());
            }
        }
        return enabledIds.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(enabledIds);
    }

    /**
     * 在平台共享表视角下加载全部菜单并解析当前停用扩展应隐藏的菜单与空目录主键集合。
     *
     * @return 应隐藏的停用扩展菜单及被掏空目录主键只读集合；无命中时返回空集合
     */
    public Set<Long> loadDisabledExtensionHiddenMenuIds() {
        List<SysMenu> allMenus = loadMinimalMenus();
        return resolveDisabledExtensionHiddenMenuIds(allMenus);
    }

    /**
     * 基于历史绑定集合一次性装载菜单树并解析应脱敏及保留的主键列表（包含直接归属停用扩展的节点与
     * 仅凭停用扩展子孙支撑的共享休眠 {@code M} 目录）。
     *
     * @param existingBoundIds 当前数据库已绑定的菜单主键集合
     * @return 按原有顺序去重后的休眠保留主键列表；无交集或入参为空时返回空集合
     */
    public List<Long> loadDormantPreservedMenuIds(Collection<Long> existingBoundIds) {
        if (CollectionUtils.isEmpty(existingBoundIds)) {
            return Collections.emptyList();
        }
        List<SysMenu> allMenus = loadMinimalMenus();
        Set<Long> disabledHiddenIds = resolveDisabledExtensionHiddenMenuIds(allMenus);
        return resolveDormantPreservedMenuIds(existingBoundIds, allMenus, disabledHiddenIds);
    }

    private List<SysMenu> loadMinimalMenus() {
        List<SysMenu> allMenus = TenantContextHolder.runWithoutTenant(() -> sysMenuMapper.selectList(
                Wrappers.<SysMenu>lambdaQuery()
                        .select(
                                SysMenu::getId,
                                SysMenu::getParentId,
                                SysMenu::getMenuType,
                                SysMenu::getPath,
                                SysMenu::getComponent,
                                SysMenu::getPerms
                        )
        ));
        return SystemContextSupport.safeList(allMenus);
    }

    /**
     * 基于已装载的菜单集合纯内存解析停用扩展子树及因唯一子孙停用而掏空的 {@code M} 目录主键集合（循环引用安全）。
     *
     * @param allMenus 已加载菜单节点列表
     * @return 应隐藏的停用扩展菜单及空目录主键只读集合；无命中时返回空集合
     */
    public Set<Long> resolveDisabledExtensionHiddenMenuIds(List<SysMenu> allMenus) {
        if (CollectionUtils.isEmpty(allMenus)) {
            return Collections.emptySet();
        }
        List<SysMenu> validMenus = new ArrayList<>(allMenus.size());
        Map<Long, SysMenu> menusById = new HashMap<>(allMenus.size());
        for (SysMenu menu : allMenus) {
            if (menu == null || menu.getId() == null) {
                continue;
            }
            validMenus.add(menu);
            menusById.putIfAbsent(menu.getId(), menu);
        }
        if (validMenus.isEmpty()) {
            return Collections.emptySet();
        }

        Set<String> enabledExtensionIds = getEnabledExtensionIds();
        Map<Long, List<SysMenu>> childrenMap = MenuTreeSupport.groupByParentId(validMenus);
        Set<Long> hiddenIds = new HashSet<>();
        Set<Long> visited = new HashSet<>(validMenus.size());

        // 1. 自顶向下命中停用扩展（路径/组件/权限三前缀）并连同整个后代子树一并标记隐藏
        for (SysMenu menu : validMenus) {
            Long parentId = menu.getParentId();
            boolean rootOrOrphan = parentId == null || parentId == 0L || !menusById.containsKey(parentId);
            if (rootOrOrphan && !visited.contains(menu.getId())) {
                traverseDisabledSubtree(menu.getId(), menusById, childrenMap, enabledExtensionIds, hiddenIds, visited);
            }
        }
        // 兜底覆盖无显式根节点的孤立环路片段，避免漏判与重复扫描
        for (SysMenu menu : validMenus) {
            if (!visited.contains(menu.getId())) {
                traverseDisabledSubtree(menu.getId(), menusById, childrenMap, enabledExtensionIds, hiddenIds, visited);
            }
        }

        if (hiddenIds.isEmpty()) {
            return Collections.emptySet();
        }

        // 2. 正向可达不动点：保留“自身未命中停用且非目录”或“原本就为空目录”或“仍可触达可见子节点”的节点；
        //    其余因全部子孙被隐藏（含仅含停用扩展的死环目录）而丧失可见子树的目录节点一律并入隐藏集合
        Set<Long> visibleIds = new HashSet<>(menusById.size());
        for (SysMenu menu : menusById.values()) {
            Long id = menu.getId();
            if (hiddenIds.contains(id)) {
                continue;
            }
            if (MenuTypeEnum.fromCode(menu.getMenuType()) != MenuTypeEnum.DIRECTORY
                    || !hasValidChild(childrenMap.get(id))) {
                visibleIds.add(id);
            }
        }
        boolean changed;
        do {
            changed = false;
            for (SysMenu menu : menusById.values()) {
                Long id = menu.getId();
                if (hiddenIds.contains(id) || visibleIds.contains(id)) {
                    continue;
                }
                if (hasAnyVisibleChild(childrenMap.get(id), visibleIds) && visibleIds.add(id)) {
                    changed = true;
                }
            }
        } while (changed);

        for (Long id : menusById.keySet()) {
            if (!visibleIds.contains(id)) {
                hiddenIds.add(id);
            }
        }

        return Collections.unmodifiableSet(hiddenIds);
    }

    /**
     * 基于给定全量菜单与停用隐藏集合，解析历史绑定中需脱敏与自动保留的休眠菜单主键列表（含仅靠停用扩展
     * 子孙支撑的共享 {@code M} 祖先目录，避免半选前端树误勾选可见兄弟节点或触发假缩减报错）。
     *
     * @param existingBoundIds  当前数据库已绑定的菜单主键集合
     * @param allMenus          全量菜单节点列表
     * @param disabledHiddenIds 已判定的停用扩展与纯停用空目录主键集合
     * @return 按原有顺序去重后的休眠保留主键列表；无交集时返回空集合
     */
    public static List<Long> resolveDormantPreservedMenuIds(
            Collection<Long> existingBoundIds,
            List<SysMenu> allMenus,
            Set<Long> disabledHiddenIds
    ) {
        if (CollectionUtils.isEmpty(existingBoundIds) || CollectionUtils.isEmpty(disabledHiddenIds)) {
            return Collections.emptyList();
        }
        Set<Long> boundSet = new HashSet<>();
        boolean hasDirectDisabled = false;
        for (Long id : existingBoundIds) {
            if (id != null && id > 0L) {
                boundSet.add(id);
                if (disabledHiddenIds.contains(id)) {
                    hasDirectDisabled = true;
                }
            }
        }
        if (!hasDirectDisabled || CollectionUtils.isEmpty(allMenus)) {
            return extractPreservedIds(existingBoundIds, disabledHiddenIds);
        }

        List<SysMenu> validMenus = new ArrayList<>(allMenus.size());
        Map<Long, SysMenu> menusById = new HashMap<>(allMenus.size());
        for (SysMenu menu : allMenus) {
            if (menu == null || menu.getId() == null) {
                continue;
            }
            validMenus.add(menu);
            menusById.putIfAbsent(menu.getId(), menu);
        }
        Map<Long, List<SysMenu>> childrenMap = MenuTreeSupport.groupByParentId(validMenus);

        Set<Long> dormantIds = new HashSet<>(disabledHiddenIds);
        for (Long boundId : boundSet) {
            if (dormantIds.contains(boundId)) {
                continue;
            }
            SysMenu menu = menusById.get(boundId);
            if (menu == null || MenuTypeEnum.fromCode(menu.getMenuType()) != MenuTypeEnum.DIRECTORY) {
                continue;
            }
            DescendantSupport support = inspectBoundDescendants(boundId, childrenMap, boundSet, disabledHiddenIds);
            if (support.hasBoundDisabled() && !support.hasBoundVisibleNonDir()) {
                dormantIds.add(boundId);
            }
        }
        return extractPreservedIds(existingBoundIds, dormantIds);
    }

    /**
     * 按原有顺序提取历史绑定中归属停用扩展（含因停用掏空隐藏目录）的保留菜单主键列表。
     *
     * @param existingBoundIds  当前数据库已绑定的菜单主键列表
     * @param disabledHiddenIds 当前应隐藏的停用扩展菜单主键集合
     * @return 保序去重后的需保留停用扩展菜单主键列表；无交集时返回空集合
     */
    public static List<Long> extractPreservedIds(
            Collection<Long> existingBoundIds,
            Set<Long> disabledHiddenIds
    ) {
        if (CollectionUtils.isEmpty(existingBoundIds) || CollectionUtils.isEmpty(disabledHiddenIds)) {
            return Collections.emptyList();
        }
        Set<Long> preserved = new LinkedHashSet<>();
        for (Long id : existingBoundIds) {
            if (id != null && id > 0L && disabledHiddenIds.contains(id)) {
                preserved.add(id);
            }
        }
        return preserved.isEmpty() ? Collections.emptyList() : List.copyOf(preserved);
    }

    /**
     * 从原始提交列表中排除指定集合元素；保留原始 {@code null} 与非正数非法值以便下游参数校验精确报错。
     *
     * @param rawIds      待过滤的原始主键列表
     * @param excludedIds 需要剔除的主键集合
     * @return 过滤后的新列表；原始列表为空时返回空集合
     */
    public static List<Long> excludeIds(Collection<Long> rawIds, Collection<Long> excludedIds) {
        if (CollectionUtils.isEmpty(rawIds)) {
            return Collections.emptyList();
        }
        if (CollectionUtils.isEmpty(excludedIds)) {
            return new ArrayList<>(rawIds);
        }
        Set<Long> excludedSet = new HashSet<>(excludedIds);
        List<Long> filtered = new ArrayList<>(rawIds.size());
        for (Long id : rawIds) {
            if (id != null && excludedSet.contains(id)) {
                continue;
            }
            filtered.add(id);
        }
        return filtered.isEmpty() ? Collections.emptyList() : filtered;
    }

    /**
     * 按可见菜单优先顺序并入停用扩展保留菜单主键并去重。
     *
     * @param visibleIds   通过常规校验的可见菜单主键集合
     * @param preservedIds 需自动保留的停用扩展历史绑定主键集合
     * @return 保序去重后的最终持久化菜单主键列表；均为空时返回空集合
     */
    public static List<Long> mergePreservedIds(Collection<Long> visibleIds, Collection<Long> preservedIds) {
        if (CollectionUtils.isEmpty(visibleIds) && CollectionUtils.isEmpty(preservedIds)) {
            return Collections.emptyList();
        }
        Set<Long> merged = new LinkedHashSet<>();
        if (!CollectionUtils.isEmpty(visibleIds)) {
            for (Long id : visibleIds) {
                if (id != null && id > 0L) {
                    merged.add(id);
                }
            }
        }
        if (!CollectionUtils.isEmpty(preservedIds)) {
            for (Long id : preservedIds) {
                if (id != null && id > 0L) {
                    merged.add(id);
                }
            }
        }
        return merged.isEmpty() ? Collections.emptyList() : List.copyOf(merged);
    }

    /**
     * 自底向上递归裁剪原先持有子节点、但经过状态或平台过滤后子节点全空的 {@code M} 目录节点。
     *
     * @param nodes                         已装配树节点列表
     * @param originalParentIdsWithChildren 原始菜单全集中原本至少拥有 1 个子节点的父节点主键集合
     * @return 裁剪空壳目录后的树节点列表；无剩余节点时返回空集合
     */
    public static List<MenuTreeVO> pruneEmptiedDirectories(
            List<MenuTreeVO> nodes,
            Set<Long> originalParentIdsWithChildren
    ) {
        if (CollectionUtils.isEmpty(nodes)) {
            return Collections.emptyList();
        }
        if (CollectionUtils.isEmpty(originalParentIdsWithChildren)) {
            return nodes;
        }
        return pruneEmptiedDirectoriesRecursive(nodes, originalParentIdsWithChildren, new HashSet<>());
    }

    private static List<MenuTreeVO> pruneEmptiedDirectoriesRecursive(
            List<MenuTreeVO> nodes,
            Set<Long> originalParentIdsWithChildren,
            Set<Long> visited
    ) {
        if (CollectionUtils.isEmpty(nodes)) {
            return Collections.emptyList();
        }
        List<MenuTreeVO> pruned = new ArrayList<>(nodes.size());
        for (MenuTreeVO node : nodes) {
            if (node == null) {
                continue;
            }
            Long nodeId = node.getId();
            if (nodeId != null && !visited.add(nodeId)) {
                continue;
            }
            List<MenuTreeVO> prunedChildren = pruneEmptiedDirectoriesRecursive(
                    node.getChildren(), originalParentIdsWithChildren, visited
            );
            boolean isDirectory = MenuTypeEnum.fromCode(node.getMenuType()) == MenuTypeEnum.DIRECTORY;
            if (isDirectory
                    && nodeId != null
                    && originalParentIdsWithChildren.contains(nodeId)
                    && prunedChildren.isEmpty()) {
                continue;
            }
            pruned.add(copyWithChildren(node, prunedChildren));
        }
        return pruned.isEmpty() ? Collections.emptyList() : pruned;
    }

    private static DescendantSupport inspectBoundDescendants(
            Long rootDirId,
            Map<Long, List<SysMenu>> childrenMap,
            Set<Long> boundSet,
            Set<Long> disabledHiddenIds
    ) {
        boolean hasBoundDisabled = false;
        Set<Long> visited = new HashSet<>();
        visited.add(rootDirId);
        Deque<Long> stack = new ArrayDeque<>();
        stack.push(rootDirId);
        while (!stack.isEmpty()) {
            Long currentId = stack.pop();
            List<SysMenu> children = childrenMap.get(currentId);
            if (CollectionUtils.isEmpty(children)) {
                continue;
            }
            for (SysMenu child : children) {
                if (child == null || child.getId() == null || !visited.add(child.getId())) {
                    continue;
                }
                Long childId = child.getId();
                if (boundSet.contains(childId)) {
                    if (disabledHiddenIds.contains(childId)) {
                        hasBoundDisabled = true;
                    } else if (MenuTypeEnum.fromCode(child.getMenuType()) != MenuTypeEnum.DIRECTORY) {
                        return new DescendantSupport(true, true);
                    }
                }
                stack.push(childId);
            }
        }
        return new DescendantSupport(hasBoundDisabled, false);
    }

    private record DescendantSupport(boolean hasBoundDisabled, boolean hasBoundVisibleNonDir) {
    }

    private static void traverseDisabledSubtree(
            Long nodeId,
            Map<Long, SysMenu> menusById,
            Map<Long, List<SysMenu>> childrenMap,
            Set<String> enabledExtensionIds,
            Set<Long> hiddenIds,
            Set<Long> visited
    ) {
        if (nodeId == null || !visited.add(nodeId)) {
            return;
        }
        SysMenu node = menusById.get(nodeId);
        if (node != null && isDisabledExtensionNode(node, enabledExtensionIds)) {
            markSubtreeHidden(nodeId, childrenMap, hiddenIds, visited);
            return;
        }
        List<SysMenu> children = childrenMap.get(nodeId);
        if (CollectionUtils.isEmpty(children)) {
            return;
        }
        for (SysMenu child : children) {
            if (child != null && child.getId() != null && !visited.contains(child.getId())) {
                traverseDisabledSubtree(child.getId(), menusById, childrenMap, enabledExtensionIds, hiddenIds, visited);
            }
        }
    }

    private static void markSubtreeHidden(
            Long rootId,
            Map<Long, List<SysMenu>> childrenMap,
            Set<Long> hiddenIds,
            Set<Long> visited
    ) {
        if (rootId == null || !hiddenIds.add(rootId)) {
            return;
        }
        visited.add(rootId);
        List<SysMenu> children = childrenMap.get(rootId);
        if (CollectionUtils.isEmpty(children)) {
            return;
        }
        for (SysMenu child : children) {
            if (child != null && child.getId() != null && !hiddenIds.contains(child.getId())) {
                markSubtreeHidden(child.getId(), childrenMap, hiddenIds, visited);
            }
        }
    }

    private static boolean isDisabledExtensionNode(SysMenu node, Set<String> enabledExtensionIds) {
        Set<String> matchedExtensionIds = ExtensionMenuMatcher.extractExtensionIds(
                node.getPath(), node.getComponent(), node.getPerms()
        );
        if (matchedExtensionIds.isEmpty()) {
            return false;
        }
        for (String extensionId : matchedExtensionIds) {
            if (!enabledExtensionIds.contains(extensionId)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasValidChild(List<SysMenu> children) {
        if (CollectionUtils.isEmpty(children)) {
            return false;
        }
        for (SysMenu child : children) {
            if (child != null && child.getId() != null) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasAnyVisibleChild(List<SysMenu> children, Set<Long> visibleIds) {
        if (CollectionUtils.isEmpty(children)) {
            return false;
        }
        for (SysMenu child : children) {
            if (child != null && child.getId() != null && visibleIds.contains(child.getId())) {
                return true;
            }
        }
        return false;
    }

    private static MenuTreeVO copyWithChildren(MenuTreeVO node, List<MenuTreeVO> children) {
        return MenuTreeVO.builder()
                .id(node.getId())
                .parentId(node.getParentId())
                .menuType(node.getMenuType())
                .title(node.getTitle())
                .name(node.getName())
                .path(node.getPath())
                .component(node.getComponent())
                .redirect(node.getRedirect())
                .perms(node.getPerms())
                .icon(node.getIcon())
                .sort(node.getSort())
                .visible(node.getVisible())
                .status(node.getStatus())
                .keepAlive(node.getKeepAlive())
                .isExternal(node.getIsExternal())
                .platformOnly(node.getPlatformOnly())
                .createTime(node.getCreateTime())
                .children(CollectionUtils.isEmpty(children) ? Collections.emptyList() : children)
                .build();
    }
}
