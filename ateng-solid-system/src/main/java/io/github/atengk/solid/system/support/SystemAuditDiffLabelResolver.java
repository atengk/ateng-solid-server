package io.github.atengk.solid.system.support;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.mybatisplus.context.DataPermissionContextHolder;
import io.github.atengk.solid.common.spi.audit.AuditDiffLabeledValue;
import io.github.atengk.solid.system.entity.SysDept;
import io.github.atengk.solid.system.entity.SysMenu;
import io.github.atengk.solid.system.entity.SysPost;
import io.github.atengk.solid.system.entity.SysRole;
import io.github.atengk.solid.system.entity.SysTenantPackage;
import io.github.atengk.solid.system.entity.SysUser;
import io.github.atengk.solid.system.mapper.SysDeptMapper;
import io.github.atengk.solid.system.mapper.SysMenuMapper;
import io.github.atengk.solid.system.mapper.SysPostMapper;
import io.github.atengk.solid.system.mapper.SysRoleMapper;
import io.github.atengk.solid.system.mapper.SysTenantPackageMapper;
import io.github.atengk.solid.system.mapper.SysUserMapper;
import io.github.atengk.solid.system.service.SysDictQueryService;
import io.github.atengk.solid.system.vo.DictDataVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 系统管理域字段变更审计批量译文解析与休眠扩展菜单脱敏过滤支撑，
 * 避免写链路循环查询产生 N+1 并在记录瞬间固化业务对象可读名称快照。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Component
@RequiredArgsConstructor
public class SystemAuditDiffLabelResolver {

    private static final DateTimeFormatter DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Map<String, String> DEFAULT_GENDER_LABELS = Map.of("0", "男", "1", "女", "2", "未知");

    private final SysDeptMapper sysDeptMapper;
    private final SysRoleMapper sysRoleMapper;
    private final SysPostMapper sysPostMapper;
    private final SysMenuMapper sysMenuMapper;
    private final SysTenantPackageMapper sysTenantPackageMapper;
    private final SysUserMapper sysUserMapper;
    private final ExtensionMenuSupport extensionMenuSupport;
    private final SysDictQueryService sysDictQueryService;

    /**
     * 加载当前生效的用户性别字典编码到展示标签映射视图。
     *
     * @return 性别编码与标签不可变映射
     */
    public Map<String, String> loadGenderLabelMap() {
        List<DictDataVO> items = sysDictQueryService.listActiveDataByType(UserContactAndDictSupport.GENDER_DICT_TYPE);
        if (CollectionUtils.isEmpty(items)) {
            return DEFAULT_GENDER_LABELS;
        }
        Map<String, String> labels = new LinkedHashMap<>(items.size());
        for (DictDataVO item : items) {
            if (item != null && StringUtils.hasText(item.getDictValue()) && StringUtils.hasText(item.getDictLabel())) {
                labels.putIfAbsent(item.getDictValue().trim(), item.getDictLabel().trim());
            }
        }
        return labels.isEmpty() ? DEFAULT_GENDER_LABELS : Collections.unmodifiableMap(labels);
    }

    /**
     * 批量加载指定租户下的部门主键与名称映射（无 N+1 查询，绕过个人数据权限以防翻译缺失）。
     *
     * @param tenantId 目标租户主键
     * @param deptIds  部门主键集合
     * @return 部门主键到名称的不可变映射
     */
    public Map<Long, String> loadDeptNameMap(Long tenantId, Collection<Long> deptIds) {
        List<Long> distinctIds = deduplicatePositiveIds(deptIds);
        if (tenantId == null || distinctIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<SysDept> depts = DataPermissionContextHolder.runWithoutPermission(() ->
                TenantContextHolder.runWithTenant(tenantId, () -> sysDeptMapper.selectList(
                        Wrappers.<SysDept>lambdaQuery()
                                .select(SysDept::getId, SysDept::getDeptName)
                                .eq(SysDept::getTenantId, tenantId)
                                .in(SysDept::getId, distinctIds)
                ))
        );
        if (CollectionUtils.isEmpty(depts)) {
            return Collections.emptyMap();
        }
        Map<Long, String> map = new HashMap<>(depts.size());
        for (SysDept dept : depts) {
            if (dept != null && dept.getId() != null && StringUtils.hasText(dept.getDeptName())) {
                map.putIfAbsent(dept.getId(), dept.getDeptName().trim());
            }
        }
        return map.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(map);
    }

    /**
     * 批量加载指定租户下的角色主键与名称映射。
     *
     * @param tenantId 目标租户主键
     * @param roleIds  角色主键集合
     * @return 角色主键到名称的不可变映射
     */
    public Map<Long, String> loadRoleNameMap(Long tenantId, Collection<Long> roleIds) {
        List<Long> distinctIds = deduplicatePositiveIds(roleIds);
        if (tenantId == null || distinctIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<SysRole> roles = TenantContextHolder.runWithTenant(tenantId, () -> sysRoleMapper.selectList(
                Wrappers.<SysRole>lambdaQuery()
                        .select(SysRole::getId, SysRole::getRoleName)
                        .eq(SysRole::getTenantId, tenantId)
                        .in(SysRole::getId, distinctIds)
        ));
        if (CollectionUtils.isEmpty(roles)) {
            return Collections.emptyMap();
        }
        Map<Long, String> map = new HashMap<>(roles.size());
        for (SysRole role : roles) {
            if (role != null && role.getId() != null && StringUtils.hasText(role.getRoleName())) {
                map.putIfAbsent(role.getId(), role.getRoleName().trim());
            }
        }
        return map.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(map);
    }

    /**
     * 批量加载指定租户下的岗位主键与名称映射。
     *
     * @param tenantId 目标租户主键
     * @param postIds  岗位主键集合
     * @return 岗位主键到名称的不可变映射
     */
    public Map<Long, String> loadPostNameMap(Long tenantId, Collection<Long> postIds) {
        List<Long> distinctIds = deduplicatePositiveIds(postIds);
        if (tenantId == null || distinctIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<SysPost> posts = TenantContextHolder.runWithTenant(tenantId, () -> sysPostMapper.selectList(
                Wrappers.<SysPost>lambdaQuery()
                        .select(SysPost::getId, SysPost::getPostName)
                        .eq(SysPost::getTenantId, tenantId)
                        .in(SysPost::getId, distinctIds)
        ));
        if (CollectionUtils.isEmpty(posts)) {
            return Collections.emptyMap();
        }
        Map<Long, String> map = new HashMap<>(posts.size());
        for (SysPost post : posts) {
            if (post != null && post.getId() != null && StringUtils.hasText(post.getPostName())) {
                map.putIfAbsent(post.getId(), post.getPostName().trim());
            }
        }
        return map.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(map);
    }

    /**
     * 批量加载平台租户套餐主键与名称映射。
     *
     * @param packageIds 套餐主键集合
     * @return 套餐主键到名称的不可变映射
     */
    public Map<Long, String> loadPackageNameMap(Collection<Long> packageIds) {
        List<Long> distinctIds = deduplicatePositiveIds(packageIds);
        if (distinctIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<SysTenantPackage> packages = TenantContextHolder.runWithoutTenant(() -> sysTenantPackageMapper.selectList(
                Wrappers.<SysTenantPackage>lambdaQuery()
                        .select(SysTenantPackage::getId, SysTenantPackage::getPackageName)
                        .in(SysTenantPackage::getId, distinctIds)
        ));
        if (CollectionUtils.isEmpty(packages)) {
            return Collections.emptyMap();
        }
        Map<Long, String> map = new HashMap<>(packages.size());
        for (SysTenantPackage pkg : packages) {
            if (pkg != null && pkg.getId() != null && StringUtils.hasText(pkg.getPackageName())) {
                map.putIfAbsent(pkg.getId(), pkg.getPackageName().trim());
            }
        }
        return map.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(map);
    }

    /**
     * 批量加载指定租户下用户主键到可读标识（{@code username (nickname)}）的映射。
     *
     * @param tenantId 目标租户主键
     * @param userIds  用户主键集合
     * @return 用户主键到可读标签的不可变映射
     */
    public Map<Long, String> loadUserLabelMap(Long tenantId, Collection<Long> userIds) {
        List<Long> distinctIds = deduplicatePositiveIds(userIds);
        if (tenantId == null || distinctIds.isEmpty()) {
            return Collections.emptyMap();
        }
        List<SysUser> users = DataPermissionContextHolder.runWithoutPermission(() ->
                TenantContextHolder.runWithTenant(tenantId, () -> sysUserMapper.selectList(
                        Wrappers.<SysUser>lambdaQuery()
                                .select(SysUser::getId, SysUser::getUsername, SysUser::getNickname)
                                .eq(SysUser::getTenantId, tenantId)
                                .in(SysUser::getId, distinctIds)
                ))
        );
        if (CollectionUtils.isEmpty(users)) {
            return Collections.emptyMap();
        }
        Map<Long, String> map = new HashMap<>(users.size());
        for (SysUser user : users) {
            if (user != null && user.getId() != null) {
                map.putIfAbsent(user.getId(), formatUserLabel(user.getUsername(), user.getNickname()));
            }
        }
        return map.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(map);
    }

    /**
     * 加载全量菜单元数据与停用扩展掩码快照，用于单次构建菜单上下文路径译文与休眠过滤视图。
     *
     * @return 菜单译文解析快照
     */
    public MenuLabelSnapshot loadMenuLabelSnapshot() {
        List<SysMenu> allMenus = TenantContextHolder.runWithoutTenant(() -> sysMenuMapper.selectList(
                Wrappers.<SysMenu>lambdaQuery()
                        .select(
                                SysMenu::getId,
                                SysMenu::getParentId,
                                SysMenu::getMenuType,
                                SysMenu::getTitle,
                                SysMenu::getPath,
                                SysMenu::getComponent,
                                SysMenu::getPerms
                        )
                        .orderByAsc(SysMenu::getSort)
                        .orderByAsc(SysMenu::getId)
        ));
        return buildMenuLabelSnapshot(allMenus);
    }

    /**
     * 基于既有全量菜单列表构建菜单译文快照，避免调用方重复查库。
     *
     * @param allMenus 已加载的菜单列表
     * @return 菜单译文解析快照
     */
    public MenuLabelSnapshot buildMenuLabelSnapshot(List<SysMenu> allMenus) {
        List<SysMenu> safeMenus = SystemContextSupport.safeList(allMenus);
        if (safeMenus.isEmpty()) {
            return new MenuLabelSnapshot(Collections.emptyList(), Collections.emptyMap(), Collections.emptySet());
        }
        Map<Long, SysMenu> menuById = new HashMap<>(safeMenus.size());
        for (SysMenu menu : safeMenus) {
            if (menu != null && menu.getId() != null) {
                menuById.putIfAbsent(menu.getId(), menu);
            }
        }
        Set<Long> disabledHiddenIds = extensionMenuSupport.resolveDisabledExtensionHiddenMenuIds(safeMenus);
        return new MenuLabelSnapshot(safeMenus, Collections.unmodifiableMap(menuById), disabledHiddenIds);
    }

    /**
     * 将主键集合按名称映射表转换为 {@link AuditDiffLabeledValue} 列表（未命中时回退主键字符串）。
     *
     * @param ids     主键集合
     * @param nameMap 主键与可读名称映射
     * @return 保序去重后的值对列表
     */
    public static List<AuditDiffLabeledValue> toLabeledValues(Collection<Long> ids, Map<Long, String> nameMap) {
        List<Long> distinctIds = deduplicatePositiveIds(ids);
        if (distinctIds.isEmpty()) {
            return Collections.emptyList();
        }
        List<AuditDiffLabeledValue> values = new ArrayList<>(distinctIds.size());
        for (Long id : distinctIds) {
            String raw = String.valueOf(id);
            String label = nameMap != null ? nameMap.get(id) : null;
            values.add(AuditDiffLabeledValue.of(raw, StringUtils.hasText(label) ? label : raw));
        }
        return Collections.unmodifiableList(values);
    }

    /**
     * 过滤正整数主键并保序去重。
     *
     * @param rawIds 原始主键集合
     * @return 去重后的正整数主键列表
     */
    public static List<Long> deduplicatePositiveIds(Collection<Long> rawIds) {
        if (CollectionUtils.isEmpty(rawIds)) {
            return Collections.emptyList();
        }
        Set<Long> distinct = new LinkedHashSet<>(rawIds.size());
        for (Long id : rawIds) {
            if (id != null && id > 0L) {
                distinct.add(id);
            }
        }
        return distinct.isEmpty() ? Collections.emptyList() : List.copyOf(distinct);
    }

    /**
     * 格式化用户对象可读标识：{@code "{username} ({nickname})"}。
     *
     * @param username 登录账号
     * @param nickname 用户昵称
     * @return 可读标识字符串
     */
    public static String formatUserLabel(String username, String nickname) {
        return formatCompositeLabel(username, nickname);
    }

    /**
     * 格式化角色对象可读标识：{@code "{roleName} ({roleKey})"}。
     *
     * @param roleName 角色名称
     * @param roleKey  角色编码
     * @return 可读标识字符串
     */
    public static String formatRoleLabel(String roleName, String roleKey) {
        return formatCompositeLabel(roleName, roleKey);
    }

    /**
     * 格式化菜单对象可读标识：{@code perms} 非空时记为 {@code "{title} [{perms}]"}，否则仅记 {@code title}。
     *
     * @param title 菜单名称
     * @param perms 权限标识
     * @return 可读标识字符串
     */
    public static String formatMenuBizLabel(String title, String perms) {
        String safeTitle = SystemContextSupport.trimToNull(title);
        String safePerms = SystemContextSupport.trimToNull(perms);
        if (safeTitle == null) {
            return safePerms;
        }
        return safePerms != null ? safeTitle + " [" + safePerms + "]" : safeTitle;
    }

    /**
     * 格式化岗位对象可读标识：{@code "{postName} ({postCode})"}。
     *
     * @param postName 岗位名称
     * @param postCode 岗位编码
     * @return 可读标识字符串
     */
    public static String formatPostLabel(String postName, String postCode) {
        return formatCompositeLabel(postName, postCode);
    }

    /**
     * 格式化租户对象可读标识：{@code "{tenantName} ({tenantCode})"}。
     *
     * @param tenantName 租户名称
     * @param tenantCode 租户编码
     * @return 可读标识字符串
     */
    public static String formatTenantLabel(String tenantName, String tenantCode) {
        return formatCompositeLabel(tenantName, tenantCode);
    }

    /**
     * 格式化系统参数对象可读标识：{@code "{configName} ({configKey})"}。
     *
     * @param configName 参数名称
     * @param configKey  参数键名
     * @return 可读标识字符串
     */
    public static String formatConfigLabel(String configName, String configKey) {
        return formatCompositeLabel(configName, configKey);
    }

    /**
     * 格式化字典类型对象可读标识：{@code "{dictName} ({dictType})"}。
     *
     * @param dictName 字典名称
     * @param dictType 字典类型编码
     * @return 可读标识字符串
     */
    public static String formatDictTypeLabel(String dictName, String dictType) {
        return formatCompositeLabel(dictName, dictType);
    }

    /**
     * 格式化字典数据对象可读标识：{@code "{dictType}: {dictLabel} ({dictValue})"}。
     *
     * @param dictType  字典类型编码
     * @param dictLabel 字典标签
     * @param dictValue 字典键值
     * @return 可读标识字符串
     */
    public static String formatDictDataLabel(String dictType, String dictLabel, String dictValue) {
        String inner = formatCompositeLabel(dictLabel, dictValue);
        String safeType = SystemContextSupport.trimToNull(dictType);
        if (safeType == null) {
            return inner;
        }
        return inner != null ? safeType + ": " + inner : safeType;
    }

    /**
     * 将 0/1 开关整型标识转换为可读文本（{@code 1 -> "是"}，{@code 0 -> "否"}）。
     *
     * @param flag 开关标识
     * @return 中文展示文本；入参为 {@code null} 时返回 {@code null}
     */
    public static String formatFlagDisplay(Integer flag) {
        if (flag == null) {
            return null;
        }
        return SystemContextSupport.isFlagTrue(flag) ? "是" : "否";
    }

    /**
     * 格式化租户账号配额展示文本（{@code -1 -> "不限"}）。
     *
     * @param accountCount 账号配额上限
     * @return 配额展示文本；入参为 {@code null} 时返回 {@code null}
     */
    public static String formatAccountCountDisplay(Integer accountCount) {
        if (accountCount == null) {
            return null;
        }
        return accountCount == -1 ? "不限" : String.valueOf(accountCount);
    }

    /**
     * 格式化日期时间为标准字符串，确保改前/改后对比口径稳定。
     *
     * @param value 日期时间对象
     * @return 格式化时间字符串；入参为 {@code null} 时返回 {@code null}
     */
    public static String formatDateTime(LocalDateTime value) {
        return value != null ? DATE_TIME_FORMATTER.format(value) : null;
    }

    /**
     * 解析外键部门主键的展示文本（顶级部门 {@code 0} 映射为“顶级部门”）。
     *
     * @param deptId      部门主键
     * @param deptNameMap 部门名称映射表
     * @return 部门可读名称；部门主键为空时返回 {@code null}
     */
    public static String resolveDeptDisplay(Long deptId, Map<Long, String> deptNameMap) {
        if (deptId == null) {
            return null;
        }
        if (deptId == 0L) {
            return "顶级部门";
        }
        String name = deptNameMap != null ? deptNameMap.get(deptId) : null;
        return StringUtils.hasText(name) ? name : String.valueOf(deptId);
    }

    /**
     * 解析主键集合元素展示文本（未命中时回退主键字符串）。
     *
     * @param id    关联实体主键
     * @param names 实体名称映射表
     * @return 可读展示名称；主键为空时返回 {@code null}
     */
    public static String resolveIdDisplay(Long id, Map<Long, String> names) {
        if (id == null) {
            return null;
        }
        String name = names != null ? names.get(id) : null;
        return StringUtils.hasText(name) ? name : String.valueOf(id);
    }

    private static String formatCompositeLabel(String primary, String secondary) {
        String p = SystemContextSupport.trimToNull(primary);
        String s = SystemContextSupport.trimToNull(secondary);
        if (p != null && s != null) {
            return p + " (" + s + ")";
        }
        return p != null ? p : s;
    }

    /**
     * 单次查询固化的菜单树与休眠扩展节点过滤快照。
     *
     * @param allMenus          全量菜单节点列表
     * @param menuById          主键到菜单节点映射
     * @param disabledHiddenIds 停用扩展应隐藏的菜单主键集合
     */
    public record MenuLabelSnapshot(
            List<SysMenu> allMenus,
            Map<Long, SysMenu> menuById,
            Set<Long> disabledHiddenIds
    ) {

        /**
         * 剔除归属停用扩展的菜单及仅凭停用扩展子孙支撑的休眠共享 {@code M} 目录，防止假阳性变更或名称泄漏。
         *
         * @param menuIds 原始菜单主键集合
         * @return 过滤且保序去重后的可见菜单主键列表
         */
        public List<Long> filterVisibleMenuIds(Collection<Long> menuIds) {
            List<Long> positiveIds = deduplicatePositiveIds(menuIds);
            if (positiveIds.isEmpty() || disabledHiddenIds == null || disabledHiddenIds.isEmpty()) {
                return positiveIds;
            }
            List<Long> dormantIds = ExtensionMenuSupport.resolveDormantPreservedMenuIds(
                    positiveIds, allMenus, disabledHiddenIds
            );
            return ExtensionMenuSupport.excludeIds(positiveIds, dormantIds);
        }

        /**
         * 将菜单主键集合转换为带上下文父路径与权限后缀的值对列表（{@code 父菜单 / 菜单名 [perms]}）。
         *
         * @param menuIds 已过滤休眠项的可见菜单主键集合
         * @return 可读菜单集合元素列表
         */
        public List<AuditDiffLabeledValue> toLabeledMenus(Collection<Long> menuIds) {
            List<Long> distinctIds = deduplicatePositiveIds(menuIds);
            if (distinctIds.isEmpty()) {
                return Collections.emptyList();
            }
            List<AuditDiffLabeledValue> result = new ArrayList<>(distinctIds.size());
            for (Long menuId : distinctIds) {
                SysMenu menu = menuById.get(menuId);
                String label = menu != null ? formatContextualMenuLabel(menu) : String.valueOf(menuId);
                result.add(AuditDiffLabeledValue.of(String.valueOf(menuId), label));
            }
            return Collections.unmodifiableList(result);
        }

        /**
         * 格式化上级菜单节点可读名称（{@code 0} 固定返回“顶级目录”）。
         *
         * @param parentId 上级菜单主键
         * @return 上级菜单上下文名称；为空返回 {@code null}
         */
        public String formatParentMenuLabel(Long parentId) {
            if (parentId == null) {
                return null;
            }
            if (parentId == 0L) {
                return "顶级目录";
            }
            SysMenu parent = menuById.get(parentId);
            return parent != null ? formatContextualMenuLabel(parent) : String.valueOf(parentId);
        }

        /**
         * 格式化菜单节点上下文名称：{@code 父菜单 / 菜单名 [perms]} 或 {@code 父菜单 / 菜单名}。
         *
         * @param menu 目标菜单实体
         * @return 上下文可读名称
         */
        public String formatContextualMenuLabel(SysMenu menu) {
            if (menu == null) {
                return null;
            }
            String selfLabel = formatMenuBizLabel(menu.getTitle(), menu.getPerms());
            Long parentId = menu.getParentId();
            if (parentId != null && parentId > 0L) {
                SysMenu parent = menuById.get(parentId);
                if (parent != null && StringUtils.hasText(parent.getTitle())) {
                    String parentTitle = parent.getTitle().trim();
                    return StringUtils.hasText(selfLabel) ? parentTitle + " / " + selfLabel : parentTitle;
                }
            }
            return StringUtils.hasText(selfLabel) ? selfLabel : String.valueOf(menu.getId());
        }
    }
}
