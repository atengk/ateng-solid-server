package io.github.atengk.solid.system.support;

import io.github.atengk.boot.core.audit.OperateTypeEnum;
import io.github.atengk.boot.core.enums.SensitiveType;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.audit.AuditDiffBizTypes;
import io.github.atengk.solid.common.spi.audit.AuditDiffCollectionSpec;
import io.github.atengk.solid.common.spi.audit.AuditDiffCommand;
import io.github.atengk.solid.common.spi.audit.AuditDiffFieldSpec;
import io.github.atengk.solid.common.spi.audit.AuditDiffLabeledValue;
import io.github.atengk.solid.common.spi.audit.AuditDiffService;
import io.github.atengk.solid.common.spi.audit.NoopAuditDiffService;
import io.github.atengk.solid.system.api.enums.ConfigTypeEnum;
import io.github.atengk.solid.system.api.enums.DataScopeType;
import io.github.atengk.solid.system.api.enums.MenuTypeEnum;
import io.github.atengk.solid.system.api.enums.VisibleStatusEnum;
import io.github.atengk.solid.system.entity.SysConfig;
import io.github.atengk.solid.system.entity.SysDept;
import io.github.atengk.solid.system.entity.SysDictData;
import io.github.atengk.solid.system.entity.SysDictType;
import io.github.atengk.solid.system.entity.SysMenu;
import io.github.atengk.solid.system.entity.SysPost;
import io.github.atengk.solid.system.entity.SysRole;
import io.github.atengk.solid.system.entity.SysTenant;
import io.github.atengk.solid.system.entity.SysTenantPackage;
import io.github.atengk.solid.system.entity.SysUser;
import io.github.atengk.solid.system.support.SystemAuditDiffLabelResolver.MenuLabelSnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 系统管理八大治理域（十项 {@code bizType}）与个人中心跨服字段级变更审计统一记录器；
 * 写路径调用前先经 {@link #isEnabled()} 短路，确保默认关闭态与单元测试零额外查询及零对象装配开销。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Component
@RequiredArgsConstructor
public class SystemAuditDiffRecorder {

    private static final String BIZ_NAME_USER = "用户";
    private static final String BIZ_NAME_ROLE = "角色";
    private static final String BIZ_NAME_MENU = "菜单";
    private static final String BIZ_NAME_DEPT = "部门";
    private static final String BIZ_NAME_POST = "岗位";
    private static final String BIZ_NAME_TENANT = "租户";
    private static final String BIZ_NAME_TENANT_PACKAGE = "租户套餐";
    private static final String BIZ_NAME_CONFIG = "系统参数";
    private static final String BIZ_NAME_DICT_TYPE = "字典类型";
    private static final String BIZ_NAME_DICT_DATA = "字典数据";

    private static final String EXTRA_CONFIG_KEY = "configKey";
    private static final String DISTINCT_OLD_PWD_MARKER = "__PREV_PASSWORD_HASH__";

    private final AuditDiffService auditDiffService;
    private final SystemAuditDiffLabelResolver labelResolver;

    /**
     * 构造关闭态无操作记录器实例（专供未启用审计的单元测试直接构造业务服务）。
     *
     * @return 关闭态 {@link SystemAuditDiffRecorder} 实例
     */
    public static SystemAuditDiffRecorder noop() {
        return new SystemAuditDiffRecorder(new NoopAuditDiffService(), null);
    }

    /**
     * 返回字段变更审计开关是否处于激活态；未开启时调用方必须跳过前置快照读取与译文组装。
     *
     * @return 审计开启返回 {@code true}，否则返回 {@code false}
     */
    public boolean isEnabled() {
        return auditDiffService != null && auditDiffService.isEnabled();
    }

    // ==================== 1. sys_user（管理端用户 + 个人中心） ====================

    /**
     * 记录新增系统用户审计快照（密码仅记不可逆加密占位，联系字段采用明文内存比对并脱敏落盘）。
     *
     * @param tenantId        所属工作租户主键
     * @param created         新建落库用户实体
     * @param rawPhone        归一化明文手机号
     * @param rawEmail        归一化明文邮箱
     * @param encodedPassword 编码后密码哈希特征
     * @param roleIds         关联角色主键列表
     * @param postIds         关联岗位主键列表
     */
    public void recordUserCreate(
            Long tenantId,
            SysUser created,
            String rawPhone,
            String rawEmail,
            String encodedPassword,
            List<Long> roleIds,
            List<Long> postIds
    ) {
        if (!isEnabled() || created == null || created.getId() == null) {
            return;
        }
        Map<String, String> genderLabels = labelResolver.loadGenderLabelMap();
        Map<Long, String> deptNames = labelResolver.loadDeptNameMap(tenantId, singletonListIfPositive(created.getDeptId()));
        Map<Long, String> roleNames = labelResolver.loadRoleNameMap(tenantId, roleIds);
        Map<Long, String> postNames = labelResolver.loadPostNameMap(tenantId, postIds);

        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_USER)
                .bizName(BIZ_NAME_USER)
                .bizId(String.valueOf(created.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatUserLabel(created.getUsername(), created.getNickname()))
                .operateType(OperateTypeEnum.INSERT)
                .tenantIdOverride(tenantId)
                .addField(AuditDiffFieldSpec.of("username", "登录账号", null, created.getUsername(), 1))
                .addField(AuditDiffFieldSpec.of("nickname", "用户昵称", null, created.getNickname(), 2))
                .addField(AuditDiffFieldSpec.withDisplay(
                        "deptId", "归属部门", null, created.getDeptId(),
                        null, SystemAuditDiffLabelResolver.resolveDeptDisplay(created.getDeptId(), deptNames), 3
                ))
                .addField(AuditDiffFieldSpec.withDisplay(
                        "gender", "性别", null, created.getGender(),
                        null, resolveMapDisplay(genderLabels, created.getGender()), 4
                ))
                .addField(AuditDiffFieldSpec.sensitive(
                        "phone", "手机号码", null, rawPhone, SensitiveType.MOBILE_PHONE, 5
                ))
                .addField(AuditDiffFieldSpec.sensitive(
                        "email", "电子邮箱", null, rawEmail, SensitiveType.EMAIL, 6
                ))
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", null, created.getStatus(), CommonStatusEnum.class, 7
                ))
                .addField(AuditDiffFieldSpec.encrypted("password", "登录密码", null, encodedPassword, 8))
                .addField(AuditDiffFieldSpec.of("remark", "备注", null, created.getRemark(), 9))
                .addCollection(AuditDiffCollectionSpec.of(
                        "roleIds", "分配角色",
                        Collections.emptyList(),
                        SystemAuditDiffLabelResolver.toLabeledValues(roleIds, roleNames),
                        10
                ))
                .addCollection(AuditDiffCollectionSpec.of(
                        "postIds", "所属岗位",
                        Collections.emptyList(),
                        SystemAuditDiffLabelResolver.toLabeledValues(postIds, postNames),
                        11
                ))
                .build());
    }

    /**
     * 记录修改系统用户基本信息、启停状态及角色/岗位集合分配的字段级差异。
     *
     * @param tenantId    所属工作租户主键
     * @param existing    变更前内存解密用户实体
     * @param newDeptId   目标部门主键
     * @param newNickname 目标昵称
     * @param newPhone    目标明文手机号
     * @param newEmail    目标明文邮箱
     * @param newGender   目标性别编码
     * @param newStatus   目标状态编码
     * @param newRemark   目标备注
     * @param oldRoleIds  变更前角色主键列表
     * @param newRoleIds  目标角色主键列表（为 {@code null} 表示未提交角色更新）
     * @param oldPostIds  变更前岗位主键列表
     * @param newPostIds  目标岗位主键列表（为 {@code null} 表示未提交岗位更新）
     */
    public void recordUserUpdate(
            Long tenantId,
            SysUser existing,
            Long newDeptId,
            String newNickname,
            String newPhone,
            String newEmail,
            String newGender,
            Integer newStatus,
            String newRemark,
            List<Long> oldRoleIds,
            List<Long> newRoleIds,
            List<Long> oldPostIds,
            List<Long> newPostIds
    ) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        Map<String, String> genderLabels = labelResolver.loadGenderLabelMap();
        Map<Long, String> deptNames = labelResolver.loadDeptNameMap(
                tenantId, collectNonNullIds(existing.getDeptId(), newDeptId)
        );
        AuditDiffCommand.Builder builder = AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_USER)
                .bizName(BIZ_NAME_USER)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatUserLabel(existing.getUsername(), newNickname))
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(tenantId)
                .addField(AuditDiffFieldSpec.of("nickname", "用户昵称", existing.getNickname(), newNickname, 1))
                .addField(AuditDiffFieldSpec.withDisplay(
                        "deptId", "归属部门", existing.getDeptId(), newDeptId,
                        SystemAuditDiffLabelResolver.resolveDeptDisplay(existing.getDeptId(), deptNames),
                        SystemAuditDiffLabelResolver.resolveDeptDisplay(newDeptId, deptNames),
                        2
                ))
                .addField(AuditDiffFieldSpec.withDisplay(
                        "gender", "性别", existing.getGender(), newGender,
                        resolveMapDisplay(genderLabels, existing.getGender()),
                        resolveMapDisplay(genderLabels, newGender),
                        3
                ))
                .addField(AuditDiffFieldSpec.sensitive(
                        "phone", "手机号码", existing.getPhone(), newPhone, SensitiveType.MOBILE_PHONE, 4
                ))
                .addField(AuditDiffFieldSpec.sensitive(
                        "email", "电子邮箱", existing.getEmail(), newEmail, SensitiveType.EMAIL, 5
                ))
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", existing.getStatus(), newStatus, CommonStatusEnum.class, 6
                ))
                .addField(AuditDiffFieldSpec.of("remark", "备注", existing.getRemark(), newRemark, 7));

        if (newRoleIds != null) {
            Map<Long, String> roleNames = labelResolver.loadRoleNameMap(
                    tenantId, mergeIds(oldRoleIds, newRoleIds)
            );
            builder.addCollection(AuditDiffCollectionSpec.of(
                    "roleIds", "分配角色",
                    SystemAuditDiffLabelResolver.toLabeledValues(oldRoleIds, roleNames),
                    SystemAuditDiffLabelResolver.toLabeledValues(newRoleIds, roleNames),
                    8
            ));
        }
        if (newPostIds != null) {
            Map<Long, String> postNames = labelResolver.loadPostNameMap(
                    tenantId, mergeIds(oldPostIds, newPostIds)
            );
            builder.addCollection(AuditDiffCollectionSpec.of(
                    "postIds", "所属岗位",
                    SystemAuditDiffLabelResolver.toLabeledValues(oldPostIds, postNames),
                    SystemAuditDiffLabelResolver.toLabeledValues(newPostIds, postNames),
                    9
            ));
        }
        auditDiffService.record(builder.build());
    }

    /**
     * 记录用户启停状态切换变更。
     *
     * @param tenantId     所属工作租户主键
     * @param existing     变更前用户实体
     * @param targetStatus 目标状态编码
     */
    public void recordUserStatusUpdate(Long tenantId, SysUser existing, Integer targetStatus) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_USER)
                .bizName(BIZ_NAME_USER)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatUserLabel(existing.getUsername(), existing.getNickname()))
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(tenantId)
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", existing.getStatus(), targetStatus, CommonStatusEnum.class, 1
                ))
                .build());
    }

    /**
     * 记录管理员重置用户登录密码事件（强制不可逆加密占位，零密码特征外泄）。
     *
     * @param tenantId        所属工作租户主键
     * @param existing        目标用户实体
     * @param encodedPassword 重置后的新密码哈希
     */
    public void recordUserPasswordReset(Long tenantId, SysUser existing, String encodedPassword) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_USER)
                .bizName(BIZ_NAME_USER)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatUserLabel(existing.getUsername(), existing.getNickname()))
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(tenantId)
                .addField(AuditDiffFieldSpec.encrypted(
                        "password",
                        "登录密码",
                        resolveDistinctOldPasswordMarker(existing.getPassword(), encodedPassword),
                        encodedPassword,
                        1
                ))
                .build());
    }

    /**
     * 记录批量删除用户事件，按用户主键拆分为 N 条同 {@code traceId} 审计记录并单批解析所有关联译文（零 N+1）。
     *
     * @param tenantId        所属工作租户主键
     * @param deletedUsers    删除前捕获的完整解密用户列表
     * @param roleIdsByUserId 删除前捕获的用户角色映射
     * @param postIdsByUserId 删除前捕获的用户岗位映射
     */
    public void recordUsersDelete(
            Long tenantId,
            List<SysUser> deletedUsers,
            Map<Long, List<Long>> roleIdsByUserId,
            Map<Long, List<Long>> postIdsByUserId
    ) {
        if (!isEnabled() || CollectionUtils.isEmpty(deletedUsers)) {
            return;
        }
        Set<Long> allDeptIds = new LinkedHashSet<>();
        Set<Long> allRoleIds = new LinkedHashSet<>();
        Set<Long> allPostIds = new LinkedHashSet<>();
        for (SysUser user : deletedUsers) {
            if (user == null || user.getId() == null) {
                continue;
            }
            if (user.getDeptId() != null && user.getDeptId() > 0L) {
                allDeptIds.add(user.getDeptId());
            }
            addAllIfNotEmpty(allRoleIds, roleIdsByUserId != null ? roleIdsByUserId.get(user.getId()) : null);
            addAllIfNotEmpty(allPostIds, postIdsByUserId != null ? postIdsByUserId.get(user.getId()) : null);
        }

        Map<String, String> genderLabels = labelResolver.loadGenderLabelMap();
        Map<Long, String> deptNames = labelResolver.loadDeptNameMap(tenantId, allDeptIds);
        Map<Long, String> roleNames = labelResolver.loadRoleNameMap(tenantId, allRoleIds);
        Map<Long, String> postNames = labelResolver.loadPostNameMap(tenantId, allPostIds);

        for (SysUser user : deletedUsers) {
            if (user == null || user.getId() == null) {
                continue;
            }
            List<Long> oldRoleIds = roleIdsByUserId != null ? roleIdsByUserId.get(user.getId()) : Collections.emptyList();
            List<Long> oldPostIds = postIdsByUserId != null ? postIdsByUserId.get(user.getId()) : Collections.emptyList();
            auditDiffService.record(AuditDiffCommand.builder()
                    .bizType(AuditDiffBizTypes.SYS_USER)
                    .bizName(BIZ_NAME_USER)
                    .bizId(String.valueOf(user.getId()))
                    .bizLabel(SystemAuditDiffLabelResolver.formatUserLabel(user.getUsername(), user.getNickname()))
                    .operateType(OperateTypeEnum.DELETE)
                    .tenantIdOverride(tenantId)
                    .addField(AuditDiffFieldSpec.of("username", "登录账号", user.getUsername(), null, 1))
                    .addField(AuditDiffFieldSpec.of("nickname", "用户昵称", user.getNickname(), null, 2))
                    .addField(AuditDiffFieldSpec.withDisplay(
                            "deptId", "归属部门", user.getDeptId(), null,
                            SystemAuditDiffLabelResolver.resolveDeptDisplay(user.getDeptId(), deptNames), null, 3
                    ))
                    .addField(AuditDiffFieldSpec.withDisplay(
                            "gender", "性别", user.getGender(), null,
                            resolveMapDisplay(genderLabels, user.getGender()), null, 4
                    ))
                    .addField(AuditDiffFieldSpec.sensitive(
                            "phone", "手机号码", user.getPhone(), null, SensitiveType.MOBILE_PHONE, 5
                    ))
                    .addField(AuditDiffFieldSpec.sensitive(
                            "email", "电子邮箱", user.getEmail(), null, SensitiveType.EMAIL, 6
                    ))
                    .addField(AuditDiffFieldSpec.withEnum(
                            "status", "状态", user.getStatus(), null, CommonStatusEnum.class, 7
                    ))
                    .addField(AuditDiffFieldSpec.of("avatar", "头像路径", user.getAvatar(), null, 8))
                    .addField(AuditDiffFieldSpec.of("remark", "备注", user.getRemark(), null, 9))
                    .addCollection(AuditDiffCollectionSpec.of(
                            "roleIds", "分配角色",
                            SystemAuditDiffLabelResolver.toLabeledValues(oldRoleIds, roleNames),
                            Collections.emptyList(),
                            10
                    ))
                    .addCollection(AuditDiffCollectionSpec.of(
                            "postIds", "所属岗位",
                            SystemAuditDiffLabelResolver.toLabeledValues(oldPostIds, postNames),
                            Collections.emptyList(),
                            11
                    ))
                    .build());
        }
    }

    /**
     * 记录个人中心修改本人资料，强制将审计归属锁定为用户自有 {@code ownerTenantId} 防跨租户观察态泄漏。
     *
     * @param ownerTenantId 用户真实归属租户主键
     * @param existing      变更前用户实体（含内存解密手机与邮箱）
     * @param newNickname   目标昵称
     * @param newGender     目标性别编码
     * @param newPhone      目标明文手机号
     * @param newEmail      目标明文邮箱
     */
    public void recordPersonalProfileUpdate(
            Long ownerTenantId,
            SysUser existing,
            String newNickname,
            String newGender,
            String newPhone,
            String newEmail
    ) {
        if (!isEnabled() || ownerTenantId == null || existing == null || existing.getId() == null) {
            return;
        }
        Map<String, String> genderLabels = labelResolver.loadGenderLabelMap();
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_USER)
                .bizName(BIZ_NAME_USER)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatUserLabel(existing.getUsername(), newNickname))
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(ownerTenantId)
                .addField(AuditDiffFieldSpec.of("nickname", "用户昵称", existing.getNickname(), newNickname, 1))
                .addField(AuditDiffFieldSpec.withDisplay(
                        "gender", "性别", existing.getGender(), newGender,
                        resolveMapDisplay(genderLabels, existing.getGender()),
                        resolveMapDisplay(genderLabels, newGender),
                        2
                ))
                .addField(AuditDiffFieldSpec.sensitive(
                        "phone", "手机号码", existing.getPhone(), newPhone, SensitiveType.MOBILE_PHONE, 3
                ))
                .addField(AuditDiffFieldSpec.sensitive(
                        "email", "电子邮箱", existing.getEmail(), newEmail, SensitiveType.EMAIL, 4
                ))
                .build());
    }

    /**
     * 记录个人中心上传更换本人头像路径变更，强制绑定用户 {@code ownerTenantId}。
     *
     * @param ownerTenantId 用户真实归属租户主键
     * @param existing      变更前用户实体
     * @param newAvatarPath 新持久对象路径
     */
    public void recordPersonalAvatarUpdate(Long ownerTenantId, SysUser existing, String newAvatarPath) {
        if (!isEnabled() || ownerTenantId == null || existing == null || existing.getId() == null) {
            return;
        }
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_USER)
                .bizName(BIZ_NAME_USER)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatUserLabel(existing.getUsername(), existing.getNickname()))
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(ownerTenantId)
                .addField(AuditDiffFieldSpec.of("avatar", "头像路径", existing.getAvatar(), newAvatarPath, 1))
                .build());
    }

    /**
     * 记录个人中心自助改密变更（强制锁定 {@code ownerTenantId} 与不可逆加密占位；排除登录静默升级场景）。
     *
     * @param ownerTenantId   用户真实归属租户主键
     * @param existing        变更前用户实体
     * @param encodedPassword 新编码密码哈希
     */
    public void recordPersonalPasswordUpdate(Long ownerTenantId, SysUser existing, String encodedPassword) {
        if (!isEnabled() || ownerTenantId == null || existing == null || existing.getId() == null) {
            return;
        }
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_USER)
                .bizName(BIZ_NAME_USER)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatUserLabel(existing.getUsername(), existing.getNickname()))
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(ownerTenantId)
                .addField(AuditDiffFieldSpec.encrypted(
                        "password",
                        "登录密码",
                        resolveDistinctOldPasswordMarker(existing.getPassword(), encodedPassword),
                        encodedPassword,
                        1
                ))
                .build());
    }

    // ==================== 2. sys_role（角色与数据权限） ====================

    /**
     * 记录新增角色及初始菜单权限绑定（同步剔除停用扩展休眠节点防泄漏）。
     *
     * @param tenantId 所属工作租户主键
     * @param created  新建角色实体
     * @param menuIds  初始授权菜单主键列表
     */
    public void recordRoleCreate(Long tenantId, SysRole created, List<Long> menuIds) {
        if (!isEnabled() || created == null || created.getId() == null) {
            return;
        }
        MenuLabelSnapshot menuSnapshot = labelResolver.loadMenuLabelSnapshot();
        List<Long> visibleMenuIds = menuSnapshot.filterVisibleMenuIds(menuIds);

        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_ROLE)
                .bizName(BIZ_NAME_ROLE)
                .bizId(String.valueOf(created.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatRoleLabel(created.getRoleName(), created.getRoleKey()))
                .operateType(OperateTypeEnum.INSERT)
                .tenantIdOverride(tenantId)
                .addField(AuditDiffFieldSpec.of("roleName", "角色名称", null, created.getRoleName(), 1))
                .addField(AuditDiffFieldSpec.of("roleKey", "角色编码", null, created.getRoleKey(), 2))
                .addField(AuditDiffFieldSpec.withEnum(
                        "dataScope", "数据权限", null, created.getDataScope(), DataScopeType.class, 3
                ))
                .addField(AuditDiffFieldSpec.of("sort", "显示排序", null, created.getSort(), 4))
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", null, created.getStatus(), CommonStatusEnum.class, 5
                ))
                .addField(AuditDiffFieldSpec.withDisplay(
                        "menuCheckStrictly", "菜单树联动", null, created.getMenuCheckStrictly(),
                        null, SystemAuditDiffLabelResolver.formatFlagDisplay(created.getMenuCheckStrictly()), 6
                ))
                .addField(AuditDiffFieldSpec.withDisplay(
                        "deptCheckStrictly", "部门树联动", null, created.getDeptCheckStrictly(),
                        null, SystemAuditDiffLabelResolver.formatFlagDisplay(created.getDeptCheckStrictly()), 7
                ))
                .addField(AuditDiffFieldSpec.of("remark", "备注", null, created.getRemark(), 8))
                .addCollection(AuditDiffCollectionSpec.of(
                        "menuIds", "菜单权限",
                        Collections.emptyList(),
                        menuSnapshot.toLabeledMenus(visibleMenuIds),
                        9
                ))
                .build());
    }

    /**
     * 记录修改角色基本信息及菜单权限集合（过滤休眠保留扩展节点，杜绝假阳性移除或名称泄漏）。
     *
     * @param tenantId             所属工作租户主键
     * @param existing             变更前角色实体
     * @param newRoleName          目标角色名称
     * @param newRoleKey           目标角色编码
     * @param newMenuCheckStrictly 目标菜单联动标记
     * @param newSort              目标排序
     * @param newStatus            目标状态
     * @param newRemark            目标备注
     * @param oldMenuIds           变更前全量菜单主键列表
     * @param finalMenuIds         变更后全量菜单主键列表
     * @param preservedDisabledIds 自动保留的休眠扩展菜单主键列表
     */
    public void recordRoleUpdate(
            Long tenantId,
            SysRole existing,
            String newRoleName,
            String newRoleKey,
            Integer newMenuCheckStrictly,
            Integer newSort,
            Integer newStatus,
            String newRemark,
            List<Long> oldMenuIds,
            List<Long> finalMenuIds,
            List<Long> preservedDisabledIds
    ) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        MenuLabelSnapshot menuSnapshot = labelResolver.loadMenuLabelSnapshot();
        List<Long> visibleOldMenuIds = filterVisibleExcludingPreserved(menuSnapshot, oldMenuIds, preservedDisabledIds);
        List<Long> visibleNewMenuIds = filterVisibleExcludingPreserved(menuSnapshot, finalMenuIds, preservedDisabledIds);

        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_ROLE)
                .bizName(BIZ_NAME_ROLE)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatRoleLabel(newRoleName, newRoleKey))
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(tenantId)
                .addField(AuditDiffFieldSpec.of("roleName", "角色名称", existing.getRoleName(), newRoleName, 1))
                .addField(AuditDiffFieldSpec.of("roleKey", "角色编码", existing.getRoleKey(), newRoleKey, 2))
                .addField(AuditDiffFieldSpec.of("sort", "显示排序", existing.getSort(), newSort, 3))
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", existing.getStatus(), newStatus, CommonStatusEnum.class, 4
                ))
                .addField(AuditDiffFieldSpec.withDisplay(
                        "menuCheckStrictly", "菜单树联动", existing.getMenuCheckStrictly(), newMenuCheckStrictly,
                        SystemAuditDiffLabelResolver.formatFlagDisplay(existing.getMenuCheckStrictly()),
                        SystemAuditDiffLabelResolver.formatFlagDisplay(newMenuCheckStrictly),
                        5
                ))
                .addField(AuditDiffFieldSpec.of("remark", "备注", existing.getRemark(), newRemark, 6))
                .addCollection(AuditDiffCollectionSpec.of(
                        "menuIds", "菜单权限",
                        menuSnapshot.toLabeledMenus(visibleOldMenuIds),
                        menuSnapshot.toLabeledMenus(visibleNewMenuIds),
                        7
                ))
                .build());
    }

    /**
     * 记录角色启停状态切换。
     *
     * @param tenantId     所属工作租户主键
     * @param existing     变更前角色实体
     * @param targetStatus 目标状态编码
     */
    public void recordRoleStatusUpdate(Long tenantId, SysRole existing, Integer targetStatus) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_ROLE)
                .bizName(BIZ_NAME_ROLE)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatRoleLabel(existing.getRoleName(), existing.getRoleKey()))
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(tenantId)
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", existing.getStatus(), targetStatus, CommonStatusEnum.class, 1
                ))
                .build());
    }

    /**
     * 记录角色数据权限范围及自定部门集合变更。
     *
     * @param tenantId                所属工作租户主键
     * @param existing                变更前角色实体
     * @param targetScope             目标数据权限范围编码
     * @param targetDeptCheckStrictly 目标部门树联动标记
     * @param oldDeptIds              变更前绑定部门主键列表
     * @param newDeptIds              目标绑定部门主键列表
     */
    public void recordRoleDataScopeUpdate(
            Long tenantId,
            SysRole existing,
            Integer targetScope,
            Integer targetDeptCheckStrictly,
            List<Long> oldDeptIds,
            List<Long> newDeptIds
    ) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        Map<Long, String> deptNames = labelResolver.loadDeptNameMap(tenantId, mergeIds(oldDeptIds, newDeptIds));
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_ROLE)
                .bizName(BIZ_NAME_ROLE)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatRoleLabel(existing.getRoleName(), existing.getRoleKey()))
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(tenantId)
                .addField(AuditDiffFieldSpec.withEnum(
                        "dataScope", "数据权限", existing.getDataScope(), targetScope, DataScopeType.class, 1
                ))
                .addField(AuditDiffFieldSpec.withDisplay(
                        "deptCheckStrictly", "部门树联动",
                        existing.getDeptCheckStrictly(), targetDeptCheckStrictly,
                        SystemAuditDiffLabelResolver.formatFlagDisplay(existing.getDeptCheckStrictly()),
                        SystemAuditDiffLabelResolver.formatFlagDisplay(targetDeptCheckStrictly),
                        2
                ))
                .addCollection(AuditDiffCollectionSpec.of(
                        "deptIds", "自定部门范围",
                        SystemAuditDiffLabelResolver.toLabeledValues(oldDeptIds, deptNames),
                        SystemAuditDiffLabelResolver.toLabeledValues(newDeptIds, deptNames),
                        3
                ))
                .build());
    }

    /**
     * 记录批量删除角色事件，拆分为 N 条同 {@code traceId} 审计记录并隐藏休眠扩展菜单名称。
     *
     * @param tenantId        所属工作租户主键
     * @param deletedRoles    删除前捕获的角色列表
     * @param menuIdsByRoleId 删除前捕获的角色菜单绑定映射
     * @param deptIdsByRoleId 删除前捕获的角色部门绑定映射
     */
    public void recordRolesDelete(
            Long tenantId,
            List<SysRole> deletedRoles,
            Map<Long, List<Long>> menuIdsByRoleId,
            Map<Long, List<Long>> deptIdsByRoleId
    ) {
        if (!isEnabled() || CollectionUtils.isEmpty(deletedRoles)) {
            return;
        }
        MenuLabelSnapshot menuSnapshot = labelResolver.loadMenuLabelSnapshot();
        Set<Long> allDeptIds = new LinkedHashSet<>();
        for (SysRole role : deletedRoles) {
            if (role != null && role.getId() != null && deptIdsByRoleId != null) {
                addAllIfNotEmpty(allDeptIds, deptIdsByRoleId.get(role.getId()));
            }
        }
        Map<Long, String> deptNames = labelResolver.loadDeptNameMap(tenantId, allDeptIds);

        for (SysRole role : deletedRoles) {
            if (role == null || role.getId() == null) {
                continue;
            }
            List<Long> rawMenuIds = menuIdsByRoleId != null ? menuIdsByRoleId.get(role.getId()) : Collections.emptyList();
            List<Long> visibleMenuIds = menuSnapshot.filterVisibleMenuIds(rawMenuIds);
            List<Long> deptIds = deptIdsByRoleId != null ? deptIdsByRoleId.get(role.getId()) : Collections.emptyList();

            auditDiffService.record(AuditDiffCommand.builder()
                    .bizType(AuditDiffBizTypes.SYS_ROLE)
                    .bizName(BIZ_NAME_ROLE)
                    .bizId(String.valueOf(role.getId()))
                    .bizLabel(SystemAuditDiffLabelResolver.formatRoleLabel(role.getRoleName(), role.getRoleKey()))
                    .operateType(OperateTypeEnum.DELETE)
                    .tenantIdOverride(tenantId)
                    .addField(AuditDiffFieldSpec.of("roleName", "角色名称", role.getRoleName(), null, 1))
                    .addField(AuditDiffFieldSpec.of("roleKey", "角色编码", role.getRoleKey(), null, 2))
                    .addField(AuditDiffFieldSpec.withEnum(
                            "dataScope", "数据权限", role.getDataScope(), null, DataScopeType.class, 3
                    ))
                    .addField(AuditDiffFieldSpec.of("sort", "显示排序", role.getSort(), null, 4))
                    .addField(AuditDiffFieldSpec.withEnum(
                            "status", "状态", role.getStatus(), null, CommonStatusEnum.class, 5
                    ))
                    .addField(AuditDiffFieldSpec.withDisplay(
                            "menuCheckStrictly", "菜单树联动", role.getMenuCheckStrictly(), null,
                            SystemAuditDiffLabelResolver.formatFlagDisplay(role.getMenuCheckStrictly()), null, 6
                    ))
                    .addField(AuditDiffFieldSpec.withDisplay(
                            "deptCheckStrictly", "部门树联动", role.getDeptCheckStrictly(), null,
                            SystemAuditDiffLabelResolver.formatFlagDisplay(role.getDeptCheckStrictly()), null, 7
                    ))
                    .addField(AuditDiffFieldSpec.of("remark", "备注", role.getRemark(), null, 8))
                    .addCollection(AuditDiffCollectionSpec.of(
                            "menuIds", "菜单权限",
                            menuSnapshot.toLabeledMenus(visibleMenuIds),
                            Collections.emptyList(),
                            9
                    ))
                    .addCollection(AuditDiffCollectionSpec.of(
                            "deptIds", "自定部门范围",
                            SystemAuditDiffLabelResolver.toLabeledValues(deptIds, deptNames),
                            Collections.emptyList(),
                            10
                    ))
                    .build());
        }
    }

    // ==================== 3. sys_menu（平台菜单树，强制 tenantIdOverride = 0L） ====================

    /**
     * 记录新增平台菜单节点（强锁归属平台租户 {@code 0}）。
     *
     * @param created  新建菜单实体
     * @param allMenus 已有菜单列表（用于同步解析父节点上下文路径）
     */
    public void recordMenuCreate(SysMenu created, List<SysMenu> allMenus) {
        if (!isEnabled() || created == null || created.getId() == null) {
            return;
        }
        MenuLabelSnapshot snapshot = labelResolver.buildMenuLabelSnapshot(allMenus);
        AuditDiffCommand.Builder builder = AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_MENU)
                .bizName(BIZ_NAME_MENU)
                .bizId(String.valueOf(created.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatMenuBizLabel(created.getTitle(), created.getPerms()))
                .operateType(OperateTypeEnum.INSERT)
                .tenantIdOverride(SolidConstants.PLATFORM_TENANT_ID);
        appendMenuDiffFields(builder, null, created, snapshot);
        auditDiffService.record(builder.build());
    }

    /**
     * 记录修改平台菜单节点本身属性（收紧 {@code platformOnly} 级联不拆写子树记录）。
     *
     * @param existing 变更前菜单实体
     * @param updated  变更后菜单快照实体
     * @param allMenus 全量菜单列表
     */
    public void recordMenuUpdate(SysMenu existing, SysMenu updated, List<SysMenu> allMenus) {
        if (!isEnabled() || existing == null || existing.getId() == null || updated == null) {
            return;
        }
        MenuLabelSnapshot snapshot = labelResolver.buildMenuLabelSnapshot(allMenus);
        AuditDiffCommand.Builder builder = AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_MENU)
                .bizName(BIZ_NAME_MENU)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatMenuBizLabel(updated.getTitle(), updated.getPerms()))
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(SolidConstants.PLATFORM_TENANT_ID);
        appendMenuDiffFields(builder, existing, updated, snapshot);
        auditDiffService.record(builder.build());
    }

    /**
     * 记录平台菜单启停状态切换。
     *
     * @param existing     变更前菜单实体
     * @param targetStatus 目标状态编码
     */
    public void recordMenuStatusUpdate(SysMenu existing, Integer targetStatus) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_MENU)
                .bizName(BIZ_NAME_MENU)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatMenuBizLabel(existing.getTitle(), existing.getPerms()))
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(SolidConstants.PLATFORM_TENANT_ID)
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", existing.getStatus(), targetStatus, CommonStatusEnum.class, 1
                ))
                .build());
    }

    /**
     * 记录删除平台菜单节点。
     *
     * @param existing 删除前菜单实体
     */
    public void recordMenuDelete(SysMenu existing) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        MenuLabelSnapshot snapshot = (existing.getParentId() != null && existing.getParentId() > 0L)
                ? labelResolver.loadMenuLabelSnapshot()
                : new MenuLabelSnapshot(Collections.emptyList(), Collections.emptyMap(), Collections.emptySet());
        AuditDiffCommand.Builder builder = AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_MENU)
                .bizName(BIZ_NAME_MENU)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatMenuBizLabel(existing.getTitle(), existing.getPerms()))
                .operateType(OperateTypeEnum.DELETE)
                .tenantIdOverride(SolidConstants.PLATFORM_TENANT_ID);
        appendMenuDiffFields(builder, existing, null, snapshot);
        auditDiffService.record(builder.build());
    }

    private static void appendMenuDiffFields(
            AuditDiffCommand.Builder builder,
            SysMenu oldMenu,
            SysMenu newMenu,
            MenuLabelSnapshot snapshot
    ) {
        Long oldParentId = oldMenu != null ? oldMenu.getParentId() : null;
        Long newParentId = newMenu != null ? newMenu.getParentId() : null;
        Integer oldKeepAlive = oldMenu != null ? oldMenu.getKeepAlive() : null;
        Integer newKeepAlive = newMenu != null ? newMenu.getKeepAlive() : null;
        Integer oldIsExternal = oldMenu != null ? oldMenu.getIsExternal() : null;
        Integer newIsExternal = newMenu != null ? newMenu.getIsExternal() : null;
        Integer oldPlatformOnly = oldMenu != null ? oldMenu.getPlatformOnly() : null;
        Integer newPlatformOnly = newMenu != null ? newMenu.getPlatformOnly() : null;

        builder.addField(AuditDiffFieldSpec.withDisplay(
                        "parentId", "上级菜单", oldParentId, newParentId,
                        snapshot.formatParentMenuLabel(oldParentId),
                        snapshot.formatParentMenuLabel(newParentId),
                        1
                ))
                .addField(AuditDiffFieldSpec.withEnum(
                        "menuType", "菜单类型",
                        oldMenu != null ? oldMenu.getMenuType() : null,
                        newMenu != null ? newMenu.getMenuType() : null,
                        MenuTypeEnum.class, 2
                ))
                .addField(AuditDiffFieldSpec.of(
                        "title", "菜单名称",
                        oldMenu != null ? oldMenu.getTitle() : null,
                        newMenu != null ? newMenu.getTitle() : null,
                        3
                ))
                .addField(AuditDiffFieldSpec.of(
                        "name", "路由名称",
                        oldMenu != null ? oldMenu.getName() : null,
                        newMenu != null ? newMenu.getName() : null,
                        4
                ))
                .addField(AuditDiffFieldSpec.of(
                        "path", "路由路径",
                        oldMenu != null ? oldMenu.getPath() : null,
                        newMenu != null ? newMenu.getPath() : null,
                        5
                ))
                .addField(AuditDiffFieldSpec.of(
                        "component", "组件路径",
                        oldMenu != null ? oldMenu.getComponent() : null,
                        newMenu != null ? newMenu.getComponent() : null,
                        6
                ))
                .addField(AuditDiffFieldSpec.of(
                        "redirect", "重定向路径",
                        oldMenu != null ? oldMenu.getRedirect() : null,
                        newMenu != null ? newMenu.getRedirect() : null,
                        7
                ))
                .addField(AuditDiffFieldSpec.of(
                        "perms", "权限标识",
                        oldMenu != null ? oldMenu.getPerms() : null,
                        newMenu != null ? newMenu.getPerms() : null,
                        8
                ))
                .addField(AuditDiffFieldSpec.of(
                        "icon", "菜单图标",
                        oldMenu != null ? oldMenu.getIcon() : null,
                        newMenu != null ? newMenu.getIcon() : null,
                        9
                ))
                .addField(AuditDiffFieldSpec.of(
                        "sort", "显示排序",
                        oldMenu != null ? oldMenu.getSort() : null,
                        newMenu != null ? newMenu.getSort() : null,
                        10
                ))
                .addField(AuditDiffFieldSpec.withEnum(
                        "visible", "显示状态",
                        oldMenu != null ? oldMenu.getVisible() : null,
                        newMenu != null ? newMenu.getVisible() : null,
                        VisibleStatusEnum.class, 11
                ))
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态",
                        oldMenu != null ? oldMenu.getStatus() : null,
                        newMenu != null ? newMenu.getStatus() : null,
                        CommonStatusEnum.class, 12
                ))
                .addField(AuditDiffFieldSpec.withDisplay(
                        "keepAlive", "是否缓存", oldKeepAlive, newKeepAlive,
                        SystemAuditDiffLabelResolver.formatFlagDisplay(oldKeepAlive),
                        SystemAuditDiffLabelResolver.formatFlagDisplay(newKeepAlive),
                        13
                ))
                .addField(AuditDiffFieldSpec.withDisplay(
                        "isExternal", "是否外链", oldIsExternal, newIsExternal,
                        SystemAuditDiffLabelResolver.formatFlagDisplay(oldIsExternal),
                        SystemAuditDiffLabelResolver.formatFlagDisplay(newIsExternal),
                        14
                ))
                .addField(AuditDiffFieldSpec.withDisplay(
                        "platformOnly", "仅平台可见", oldPlatformOnly, newPlatformOnly,
                        SystemAuditDiffLabelResolver.formatFlagDisplay(oldPlatformOnly),
                        SystemAuditDiffLabelResolver.formatFlagDisplay(newPlatformOnly),
                        15
                ));
    }

    // ==================== 4. sys_dept（部门树，排除 ancestors 与子孙级联） ====================

    /**
     * 记录新增部门节点（排除底层 {@code ancestors}，联系字段采用明文比对并脱敏落盘）。
     *
     * @param tenantId 所属工作租户主键
     * @param created  新建部门实体
     * @param rawPhone 归一化明文联系电话
     * @param rawEmail 归一化明文电子邮箱
     */
    public void recordDeptCreate(Long tenantId, SysDept created, String rawPhone, String rawEmail) {
        if (!isEnabled() || created == null || created.getId() == null) {
            return;
        }
        Map<Long, String> deptNames = labelResolver.loadDeptNameMap(tenantId, singletonListIfPositive(created.getParentId()));
        Map<Long, String> leaderNames = labelResolver.loadUserLabelMap(tenantId, singletonListIfPositive(created.getLeaderUserId()));

        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_DEPT)
                .bizName(BIZ_NAME_DEPT)
                .bizId(String.valueOf(created.getId()))
                .bizLabel(created.getDeptName())
                .operateType(OperateTypeEnum.INSERT)
                .tenantIdOverride(tenantId)
                .addField(AuditDiffFieldSpec.withDisplay(
                        "parentId", "上级部门", null, created.getParentId(),
                        null, SystemAuditDiffLabelResolver.resolveDeptDisplay(created.getParentId(), deptNames), 1
                ))
                .addField(AuditDiffFieldSpec.of("deptName", "部门名称", null, created.getDeptName(), 2))
                .addField(AuditDiffFieldSpec.of("sort", "显示排序", null, created.getSort(), 3))
                .addField(AuditDiffFieldSpec.withDisplay(
                        "leaderUserId", "部门负责人", null, created.getLeaderUserId(),
                        null, SystemAuditDiffLabelResolver.resolveIdDisplay(created.getLeaderUserId(), leaderNames), 4
                ))
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", null, created.getStatus(), CommonStatusEnum.class, 5
                ))
                .addField(AuditDiffFieldSpec.sensitive(
                        "phone", "联系电话", null, rawPhone, SensitiveType.MOBILE_PHONE, 6
                ))
                .addField(AuditDiffFieldSpec.sensitive(
                        "email", "电子邮箱", null, rawEmail, SensitiveType.EMAIL, 7
                ))
                .build());
    }

    /**
     * 记录修改部门属性（排除 {@code ancestors} 与子孙路径级联修改）。
     *
     * @param tenantId        所属工作租户主键
     * @param existing        变更前内存解密部门实体
     * @param newParentId     目标上级部门主键
     * @param newDeptName     目标部门名称
     * @param newSort         目标排序
     * @param newLeaderUserId 目标负责人主键
     * @param newPhone        目标明文电话
     * @param newEmail        目标明文邮箱
     * @param newStatus       目标状态编码
     */
    public void recordDeptUpdate(
            Long tenantId,
            SysDept existing,
            Long newParentId,
            String newDeptName,
            Integer newSort,
            Long newLeaderUserId,
            String newPhone,
            String newEmail,
            Integer newStatus
    ) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        Map<Long, String> deptNames = labelResolver.loadDeptNameMap(
                tenantId, collectNonNullIds(existing.getParentId(), newParentId)
        );
        Map<Long, String> leaderNames = labelResolver.loadUserLabelMap(
                tenantId, collectNonNullIds(existing.getLeaderUserId(), newLeaderUserId)
        );

        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_DEPT)
                .bizName(BIZ_NAME_DEPT)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(newDeptName)
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(tenantId)
                .addField(AuditDiffFieldSpec.withDisplay(
                        "parentId", "上级部门", existing.getParentId(), newParentId,
                        SystemAuditDiffLabelResolver.resolveDeptDisplay(existing.getParentId(), deptNames),
                        SystemAuditDiffLabelResolver.resolveDeptDisplay(newParentId, deptNames),
                        1
                ))
                .addField(AuditDiffFieldSpec.of("deptName", "部门名称", existing.getDeptName(), newDeptName, 2))
                .addField(AuditDiffFieldSpec.of("sort", "显示排序", existing.getSort(), newSort, 3))
                .addField(AuditDiffFieldSpec.withDisplay(
                        "leaderUserId", "部门负责人", existing.getLeaderUserId(), newLeaderUserId,
                        SystemAuditDiffLabelResolver.resolveIdDisplay(existing.getLeaderUserId(), leaderNames),
                        SystemAuditDiffLabelResolver.resolveIdDisplay(newLeaderUserId, leaderNames),
                        4
                ))
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", existing.getStatus(), newStatus, CommonStatusEnum.class, 5
                ))
                .addField(AuditDiffFieldSpec.sensitive(
                        "phone", "联系电话", existing.getPhone(), newPhone, SensitiveType.MOBILE_PHONE, 6
                ))
                .addField(AuditDiffFieldSpec.sensitive(
                        "email", "电子邮箱", existing.getEmail(), newEmail, SensitiveType.EMAIL, 7
                ))
                .build());
    }

    /**
     * 记录部门启停状态切换。
     *
     * @param tenantId     所属工作租户主键
     * @param existing     变更前部门实体
     * @param targetStatus 目标状态编码
     */
    public void recordDeptStatusUpdate(Long tenantId, SysDept existing, Integer targetStatus) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_DEPT)
                .bizName(BIZ_NAME_DEPT)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(existing.getDeptName())
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(tenantId)
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", existing.getStatus(), targetStatus, CommonStatusEnum.class, 1
                ))
                .build());
    }

    /**
     * 记录删除部门节点（排除 {@code ancestors}）。
     *
     * @param tenantId 所属工作租户主键
     * @param existing 删除前捕获的部门实体
     */
    public void recordDeptDelete(Long tenantId, SysDept existing) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        Map<Long, String> deptNames = labelResolver.loadDeptNameMap(tenantId, singletonListIfPositive(existing.getParentId()));
        Map<Long, String> leaderNames = labelResolver.loadUserLabelMap(tenantId, singletonListIfPositive(existing.getLeaderUserId()));

        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_DEPT)
                .bizName(BIZ_NAME_DEPT)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(existing.getDeptName())
                .operateType(OperateTypeEnum.DELETE)
                .tenantIdOverride(tenantId)
                .addField(AuditDiffFieldSpec.withDisplay(
                        "parentId", "上级部门", existing.getParentId(), null,
                        SystemAuditDiffLabelResolver.resolveDeptDisplay(existing.getParentId(), deptNames), null, 1
                ))
                .addField(AuditDiffFieldSpec.of("deptName", "部门名称", existing.getDeptName(), null, 2))
                .addField(AuditDiffFieldSpec.of("sort", "显示排序", existing.getSort(), null, 3))
                .addField(AuditDiffFieldSpec.withDisplay(
                        "leaderUserId", "部门负责人", existing.getLeaderUserId(), null,
                        SystemAuditDiffLabelResolver.resolveIdDisplay(existing.getLeaderUserId(), leaderNames), null, 4
                ))
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", existing.getStatus(), null, CommonStatusEnum.class, 5
                ))
                .addField(AuditDiffFieldSpec.sensitive(
                        "phone", "联系电话", existing.getPhone(), null, SensitiveType.MOBILE_PHONE, 6
                ))
                .addField(AuditDiffFieldSpec.sensitive(
                        "email", "电子邮箱", existing.getEmail(), null, SensitiveType.EMAIL, 7
                ))
                .build());
    }

    // ==================== 5. sys_post（岗位管理） ====================

    /**
     * 记录新增岗位。
     *
     * @param tenantId 所属工作租户主键
     * @param created  新建岗位实体
     */
    public void recordPostCreate(Long tenantId, SysPost created) {
        if (!isEnabled() || created == null || created.getId() == null) {
            return;
        }
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_POST)
                .bizName(BIZ_NAME_POST)
                .bizId(String.valueOf(created.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatPostLabel(created.getPostName(), created.getPostCode()))
                .operateType(OperateTypeEnum.INSERT)
                .tenantIdOverride(tenantId)
                .addField(AuditDiffFieldSpec.of("postCode", "岗位编码", null, created.getPostCode(), 1))
                .addField(AuditDiffFieldSpec.of("postName", "岗位名称", null, created.getPostName(), 2))
                .addField(AuditDiffFieldSpec.of("sort", "显示排序", null, created.getSort(), 3))
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", null, created.getStatus(), CommonStatusEnum.class, 4
                ))
                .addField(AuditDiffFieldSpec.of("remark", "备注", null, created.getRemark(), 5))
                .build());
    }

    /**
     * 记录修改岗位属性。
     *
     * @param tenantId    所属工作租户主键
     * @param existing    变更前岗位实体
     * @param newPostCode 目标岗位编码
     * @param newPostName 目标岗位名称
     * @param newSort     目标排序
     * @param newStatus   目标状态编码
     * @param newRemark   目标备注
     */
    public void recordPostUpdate(
            Long tenantId,
            SysPost existing,
            String newPostCode,
            String newPostName,
            Integer newSort,
            Integer newStatus,
            String newRemark
    ) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_POST)
                .bizName(BIZ_NAME_POST)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatPostLabel(newPostName, newPostCode))
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(tenantId)
                .addField(AuditDiffFieldSpec.of("postCode", "岗位编码", existing.getPostCode(), newPostCode, 1))
                .addField(AuditDiffFieldSpec.of("postName", "岗位名称", existing.getPostName(), newPostName, 2))
                .addField(AuditDiffFieldSpec.of("sort", "显示排序", existing.getSort(), newSort, 3))
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", existing.getStatus(), newStatus, CommonStatusEnum.class, 4
                ))
                .addField(AuditDiffFieldSpec.of("remark", "备注", existing.getRemark(), newRemark, 5))
                .build());
    }

    /**
     * 记录岗位启停状态切换。
     *
     * @param tenantId     所属工作租户主键
     * @param existing     变更前岗位实体
     * @param targetStatus 目标状态编码
     */
    public void recordPostStatusUpdate(Long tenantId, SysPost existing, Integer targetStatus) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_POST)
                .bizName(BIZ_NAME_POST)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatPostLabel(existing.getPostName(), existing.getPostCode()))
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(tenantId)
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", existing.getStatus(), targetStatus, CommonStatusEnum.class, 1
                ))
                .build());
    }

    /**
     * 记录批量删除岗位，拆分为 N 条同 {@code traceId} 审计记录。
     *
     * @param tenantId     所属工作租户主键
     * @param deletedPosts 删除前捕获的岗位实体列表
     */
    public void recordPostsDelete(Long tenantId, List<SysPost> deletedPosts) {
        if (!isEnabled() || CollectionUtils.isEmpty(deletedPosts)) {
            return;
        }
        for (SysPost post : deletedPosts) {
            if (post == null || post.getId() == null) {
                continue;
            }
            auditDiffService.record(AuditDiffCommand.builder()
                    .bizType(AuditDiffBizTypes.SYS_POST)
                    .bizName(BIZ_NAME_POST)
                    .bizId(String.valueOf(post.getId()))
                    .bizLabel(SystemAuditDiffLabelResolver.formatPostLabel(post.getPostName(), post.getPostCode()))
                    .operateType(OperateTypeEnum.DELETE)
                    .tenantIdOverride(tenantId)
                    .addField(AuditDiffFieldSpec.of("postCode", "岗位编码", post.getPostCode(), null, 1))
                    .addField(AuditDiffFieldSpec.of("postName", "岗位名称", post.getPostName(), null, 2))
                    .addField(AuditDiffFieldSpec.of("sort", "显示排序", post.getSort(), null, 3))
                    .addField(AuditDiffFieldSpec.withEnum(
                            "status", "状态", post.getStatus(), null, CommonStatusEnum.class, 4
                    ))
                    .addField(AuditDiffFieldSpec.of("remark", "备注", post.getRemark(), null, 5))
                    .build());
        }
    }

    // ==================== 6. sys_tenant（租户管理，强锁 tenantIdOverride = 0L） ====================

    /**
     * 记录新增租户主表事件（不记 {@code adminPassword}，亦不拆写自动初始化的根部门/角色/管理员记录）。
     *
     * @param created 新建落库的租户实体
     */
    public void recordTenantCreate(SysTenant created) {
        if (!isEnabled() || created == null || created.getId() == null) {
            return;
        }
        Map<Long, String> packageNames = labelResolver.loadPackageNameMap(singletonListIfPositive(created.getPackageId()));
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_TENANT)
                .bizName(BIZ_NAME_TENANT)
                .bizId(String.valueOf(created.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatTenantLabel(created.getTenantName(), created.getTenantCode()))
                .operateType(OperateTypeEnum.INSERT)
                .tenantIdOverride(SolidConstants.PLATFORM_TENANT_ID)
                .addField(AuditDiffFieldSpec.of("tenantCode", "租户编码", null, created.getTenantCode(), 1))
                .addField(AuditDiffFieldSpec.of("tenantName", "租户名称", null, created.getTenantName(), 2))
                .addField(AuditDiffFieldSpec.withDisplay(
                        "packageId", "关联套餐", null, created.getPackageId(),
                        null, SystemAuditDiffLabelResolver.resolveIdDisplay(created.getPackageId(), packageNames), 3
                ))
                .addField(AuditDiffFieldSpec.of(
                        "expireTime", "过期时间", null, SystemAuditDiffLabelResolver.formatDateTime(created.getExpireTime()), 4
                ))
                .addField(AuditDiffFieldSpec.withDisplay(
                        "accountCount", "账号配额", null, created.getAccountCount(),
                        null, SystemAuditDiffLabelResolver.formatAccountCountDisplay(created.getAccountCount()), 5
                ))
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", null, created.getStatus(), CommonStatusEnum.class, 6
                ))
                .addField(AuditDiffFieldSpec.of("remark", "备注", null, created.getRemark(), 7))
                .build());
    }

    /**
     * 记录修改平台默认租户 {@code 0}（仅允许名称与备注变化）。
     *
     * @param existing      变更前租户实体
     * @param newTenantName 目标租户名称
     * @param newRemark     目标备注
     */
    public void recordPlatformTenantUpdate(SysTenant existing, String newTenantName, String newRemark) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_TENANT)
                .bizName(BIZ_NAME_TENANT)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatTenantLabel(newTenantName, existing.getTenantCode()))
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(SolidConstants.PLATFORM_TENANT_ID)
                .addField(AuditDiffFieldSpec.of("tenantName", "租户名称", existing.getTenantName(), newTenantName, 1))
                .addField(AuditDiffFieldSpec.of("remark", "备注", existing.getRemark(), newRemark, 2))
                .build());
    }

    /**
     * 记录修改普通租户属性（换套餐缩容级联裁剪角色菜单不拆写子记录）。
     *
     * @param existing        变更前租户实体
     * @param newTenantName   目标租户名称
     * @param newPackageId    目标套餐主键
     * @param newExpireTime   目标过期时间
     * @param newAccountCount 目标账号配额
     * @param newStatus       目标状态编码
     * @param newRemark       目标备注
     */
    public void recordOrdinaryTenantUpdate(
            SysTenant existing,
            String newTenantName,
            Long newPackageId,
            LocalDateTime newExpireTime,
            Integer newAccountCount,
            Integer newStatus,
            String newRemark
    ) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        Map<Long, String> packageNames = labelResolver.loadPackageNameMap(
                collectNonNullIds(existing.getPackageId(), newPackageId)
        );
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_TENANT)
                .bizName(BIZ_NAME_TENANT)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatTenantLabel(newTenantName, existing.getTenantCode()))
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(SolidConstants.PLATFORM_TENANT_ID)
                .addField(AuditDiffFieldSpec.of("tenantName", "租户名称", existing.getTenantName(), newTenantName, 1))
                .addField(AuditDiffFieldSpec.withDisplay(
                        "packageId", "关联套餐", existing.getPackageId(), newPackageId,
                        SystemAuditDiffLabelResolver.resolveIdDisplay(existing.getPackageId(), packageNames),
                        SystemAuditDiffLabelResolver.resolveIdDisplay(newPackageId, packageNames),
                        2
                ))
                .addField(AuditDiffFieldSpec.of(
                        "expireTime", "过期时间",
                        SystemAuditDiffLabelResolver.formatDateTime(existing.getExpireTime()),
                        SystemAuditDiffLabelResolver.formatDateTime(newExpireTime),
                        3
                ))
                .addField(AuditDiffFieldSpec.withDisplay(
                        "accountCount", "账号配额", existing.getAccountCount(), newAccountCount,
                        SystemAuditDiffLabelResolver.formatAccountCountDisplay(existing.getAccountCount()),
                        SystemAuditDiffLabelResolver.formatAccountCountDisplay(newAccountCount),
                        4
                ))
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", existing.getStatus(), newStatus, CommonStatusEnum.class, 5
                ))
                .addField(AuditDiffFieldSpec.of("remark", "备注", existing.getRemark(), newRemark, 6))
                .build());
    }

    /**
     * 记录租户启停状态切换。
     *
     * @param existing     变更前租户实体
     * @param targetStatus 目标状态编码
     */
    public void recordTenantStatusUpdate(SysTenant existing, Integer targetStatus) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_TENANT)
                .bizName(BIZ_NAME_TENANT)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatTenantLabel(existing.getTenantName(), existing.getTenantCode()))
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(SolidConstants.PLATFORM_TENANT_ID)
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", existing.getStatus(), targetStatus, CommonStatusEnum.class, 1
                ))
                .build());
    }

    /**
     * 记录批量删除租户事件，拆分为 N 条同 {@code traceId} 审计记录。
     *
     * @param deletedTenants 删除前捕获的租户实体列表
     */
    public void recordTenantsDelete(List<SysTenant> deletedTenants) {
        if (!isEnabled() || CollectionUtils.isEmpty(deletedTenants)) {
            return;
        }
        Set<Long> packageIds = new LinkedHashSet<>();
        for (SysTenant tenant : deletedTenants) {
            if (tenant != null && tenant.getPackageId() != null && tenant.getPackageId() > 0L) {
                packageIds.add(tenant.getPackageId());
            }
        }
        Map<Long, String> packageNames = labelResolver.loadPackageNameMap(packageIds);

        for (SysTenant tenant : deletedTenants) {
            if (tenant == null || tenant.getId() == null) {
                continue;
            }
            auditDiffService.record(AuditDiffCommand.builder()
                    .bizType(AuditDiffBizTypes.SYS_TENANT)
                    .bizName(BIZ_NAME_TENANT)
                    .bizId(String.valueOf(tenant.getId()))
                    .bizLabel(SystemAuditDiffLabelResolver.formatTenantLabel(tenant.getTenantName(), tenant.getTenantCode()))
                    .operateType(OperateTypeEnum.DELETE)
                    .tenantIdOverride(SolidConstants.PLATFORM_TENANT_ID)
                    .addField(AuditDiffFieldSpec.of("tenantCode", "租户编码", tenant.getTenantCode(), null, 1))
                    .addField(AuditDiffFieldSpec.of("tenantName", "租户名称", tenant.getTenantName(), null, 2))
                    .addField(AuditDiffFieldSpec.withDisplay(
                            "packageId", "关联套餐", tenant.getPackageId(), null,
                            SystemAuditDiffLabelResolver.resolveIdDisplay(tenant.getPackageId(), packageNames), null, 3
                    ))
                    .addField(AuditDiffFieldSpec.of(
                            "expireTime", "过期时间", SystemAuditDiffLabelResolver.formatDateTime(tenant.getExpireTime()), null, 4
                    ))
                    .addField(AuditDiffFieldSpec.withDisplay(
                            "accountCount", "账号配额", tenant.getAccountCount(), null,
                            SystemAuditDiffLabelResolver.formatAccountCountDisplay(tenant.getAccountCount()), null, 5
                    ))
                    .addField(AuditDiffFieldSpec.withEnum(
                            "status", "状态", tenant.getStatus(), null, CommonStatusEnum.class, 6
                    ))
                    .addField(AuditDiffFieldSpec.of("remark", "备注", tenant.getRemark(), null, 7))
                    .build());
        }
    }

    // ==================== 7. sys_tenant_package（租户套餐，强锁 tenantIdOverride = 0L） ====================

    /**
     * 记录新增租户套餐及菜单权限绑定。
     *
     * @param created 新建套餐实体
     * @param menuIds 初始绑定菜单主键列表
     */
    public void recordTenantPackageCreate(SysTenantPackage created, List<Long> menuIds) {
        if (!isEnabled() || created == null || created.getId() == null) {
            return;
        }
        MenuLabelSnapshot menuSnapshot = labelResolver.loadMenuLabelSnapshot();
        List<Long> visibleMenuIds = menuSnapshot.filterVisibleMenuIds(menuIds);

        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_TENANT_PACKAGE)
                .bizName(BIZ_NAME_TENANT_PACKAGE)
                .bizId(String.valueOf(created.getId()))
                .bizLabel(created.getPackageName())
                .operateType(OperateTypeEnum.INSERT)
                .tenantIdOverride(SolidConstants.PLATFORM_TENANT_ID)
                .addField(AuditDiffFieldSpec.of("packageName", "套餐名称", null, created.getPackageName(), 1))
                .addField(AuditDiffFieldSpec.withDisplay(
                        "menuCheckStrictly", "菜单树联动", null, created.getMenuCheckStrictly(),
                        null, SystemAuditDiffLabelResolver.formatFlagDisplay(created.getMenuCheckStrictly()), 2
                ))
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", null, created.getStatus(), CommonStatusEnum.class, 3
                ))
                .addField(AuditDiffFieldSpec.of("remark", "备注", null, created.getRemark(), 4))
                .addCollection(AuditDiffCollectionSpec.of(
                        "menuIds", "套餐菜单",
                        Collections.emptyList(),
                        menuSnapshot.toLabeledMenus(visibleMenuIds),
                        5
                ))
                .build());
    }

    /**
     * 记录修改租户套餐及菜单权限（过滤休眠保留扩展节点，缩容级联裁剪各租户角色菜单不拆写子 Diff）。
     *
     * @param existing             变更前套餐实体
     * @param newPackageName       目标套餐名称
     * @param newMenuCheckStrictly 目标菜单树联动标记
     * @param newStatus            目标状态编码
     * @param newRemark            目标备注
     * @param oldMenuIds           变更前全量菜单主键列表
     * @param finalMenuIds         变更后全量菜单主键列表
     * @param preservedDisabledIds 自动保留的休眠扩展菜单主键列表
     */
    public void recordTenantPackageUpdate(
            SysTenantPackage existing,
            String newPackageName,
            Integer newMenuCheckStrictly,
            Integer newStatus,
            String newRemark,
            List<Long> oldMenuIds,
            List<Long> finalMenuIds,
            List<Long> preservedDisabledIds
    ) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        MenuLabelSnapshot menuSnapshot = labelResolver.loadMenuLabelSnapshot();
        List<Long> visibleOldMenuIds = filterVisibleExcludingPreserved(menuSnapshot, oldMenuIds, preservedDisabledIds);
        List<Long> visibleNewMenuIds = filterVisibleExcludingPreserved(menuSnapshot, finalMenuIds, preservedDisabledIds);

        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_TENANT_PACKAGE)
                .bizName(BIZ_NAME_TENANT_PACKAGE)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(newPackageName)
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(SolidConstants.PLATFORM_TENANT_ID)
                .addField(AuditDiffFieldSpec.of("packageName", "套餐名称", existing.getPackageName(), newPackageName, 1))
                .addField(AuditDiffFieldSpec.withDisplay(
                        "menuCheckStrictly", "菜单树联动",
                        existing.getMenuCheckStrictly(), newMenuCheckStrictly,
                        SystemAuditDiffLabelResolver.formatFlagDisplay(existing.getMenuCheckStrictly()),
                        SystemAuditDiffLabelResolver.formatFlagDisplay(newMenuCheckStrictly),
                        2
                ))
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", existing.getStatus(), newStatus, CommonStatusEnum.class, 3
                ))
                .addField(AuditDiffFieldSpec.of("remark", "备注", existing.getRemark(), newRemark, 4))
                .addCollection(AuditDiffCollectionSpec.of(
                        "menuIds", "套餐菜单",
                        menuSnapshot.toLabeledMenus(visibleOldMenuIds),
                        menuSnapshot.toLabeledMenus(visibleNewMenuIds),
                        5
                ))
                .build());
    }

    /**
     * 记录租户套餐启停状态切换。
     *
     * @param existing     变更前套餐实体
     * @param targetStatus 目标状态编码
     */
    public void recordTenantPackageStatusUpdate(SysTenantPackage existing, Integer targetStatus) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_TENANT_PACKAGE)
                .bizName(BIZ_NAME_TENANT_PACKAGE)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(existing.getPackageName())
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(SolidConstants.PLATFORM_TENANT_ID)
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", existing.getStatus(), targetStatus, CommonStatusEnum.class, 1
                ))
                .build());
    }

    /**
     * 记录批量删除租户套餐，拆分为 N 条同 {@code traceId} 审计记录并过滤休眠扩展菜单名称。
     *
     * @param deletedPackages    删除前捕获的套餐实体列表
     * @param menuIdsByPackageId 删除前捕获的套餐菜单映射
     */
    public void recordTenantPackagesDelete(
            List<SysTenantPackage> deletedPackages,
            Map<Long, List<Long>> menuIdsByPackageId
    ) {
        if (!isEnabled() || CollectionUtils.isEmpty(deletedPackages)) {
            return;
        }
        MenuLabelSnapshot menuSnapshot = labelResolver.loadMenuLabelSnapshot();
        for (SysTenantPackage pkg : deletedPackages) {
            if (pkg == null || pkg.getId() == null) {
                continue;
            }
            List<Long> rawMenuIds = menuIdsByPackageId != null ? menuIdsByPackageId.get(pkg.getId()) : Collections.emptyList();
            List<Long> visibleMenuIds = menuSnapshot.filterVisibleMenuIds(rawMenuIds);
            auditDiffService.record(AuditDiffCommand.builder()
                    .bizType(AuditDiffBizTypes.SYS_TENANT_PACKAGE)
                    .bizName(BIZ_NAME_TENANT_PACKAGE)
                    .bizId(String.valueOf(pkg.getId()))
                    .bizLabel(pkg.getPackageName())
                    .operateType(OperateTypeEnum.DELETE)
                    .tenantIdOverride(SolidConstants.PLATFORM_TENANT_ID)
                    .addField(AuditDiffFieldSpec.of("packageName", "套餐名称", pkg.getPackageName(), null, 1))
                    .addField(AuditDiffFieldSpec.withDisplay(
                            "menuCheckStrictly", "菜单树联动", pkg.getMenuCheckStrictly(), null,
                            SystemAuditDiffLabelResolver.formatFlagDisplay(pkg.getMenuCheckStrictly()), null, 2
                    ))
                    .addField(AuditDiffFieldSpec.withEnum(
                            "status", "状态", pkg.getStatus(), null, CommonStatusEnum.class, 3
                    ))
                    .addField(AuditDiffFieldSpec.of("remark", "备注", pkg.getRemark(), null, 4))
                    .addCollection(AuditDiffCollectionSpec.of(
                            "menuIds", "套餐菜单",
                            menuSnapshot.toLabeledMenus(visibleMenuIds),
                            Collections.emptyList(),
                            5
                    ))
                    .build());
        }
    }

    // ==================== 8. sys_config（系统参数，configValue 交由防线 3 动态裁决） ====================

    /**
     * 记录新增系统参数，附带 {@code configKey} 上下文供防线 3 条件遮蔽判定。
     *
     * @param tenantId 所属工作租户主键
     * @param created  新建系统参数实体
     */
    public void recordConfigCreate(Long tenantId, SysConfig created) {
        if (!isEnabled() || created == null || created.getId() == null) {
            return;
        }
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_CONFIG)
                .bizName(BIZ_NAME_CONFIG)
                .bizId(String.valueOf(created.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatConfigLabel(created.getConfigName(), created.getConfigKey()))
                .operateType(OperateTypeEnum.INSERT)
                .tenantIdOverride(tenantId)
                .putExtra(EXTRA_CONFIG_KEY, created.getConfigKey())
                .addField(AuditDiffFieldSpec.of("configName", "参数名称", null, created.getConfigName(), 1))
                .addField(AuditDiffFieldSpec.of("configKey", "参数键名", null, created.getConfigKey(), 2))
                .addField(AuditDiffFieldSpec.of("configValue", "参数键值", null, created.getConfigValue(), 3))
                .addField(AuditDiffFieldSpec.withEnum(
                        "configType", "参数类型", null, created.getConfigType(), ConfigTypeEnum.class, 4
                ))
                .addField(AuditDiffFieldSpec.of("remark", "备注", null, created.getRemark(), 5))
                .build());
    }

    /**
     * 记录修改系统参数。
     *
     * @param tenantId       所属工作租户主键
     * @param existing       变更前参数实体
     * @param newConfigName  目标参数名称
     * @param newConfigKey   目标参数键名
     * @param newConfigValue 目标参数键值
     * @param newConfigType  目标参数类型
     * @param newRemark      目标备注
     */
    public void recordConfigUpdate(
            Long tenantId,
            SysConfig existing,
            String newConfigName,
            String newConfigKey,
            String newConfigValue,
            String newConfigType,
            String newRemark
    ) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        String effectiveKey = StringUtils.hasText(newConfigKey) ? newConfigKey : existing.getConfigKey();
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_CONFIG)
                .bizName(BIZ_NAME_CONFIG)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatConfigLabel(newConfigName, effectiveKey))
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(tenantId)
                .putExtra(EXTRA_CONFIG_KEY, effectiveKey)
                .addField(AuditDiffFieldSpec.of("configName", "参数名称", existing.getConfigName(), newConfigName, 1))
                .addField(AuditDiffFieldSpec.of("configKey", "参数键名", existing.getConfigKey(), newConfigKey, 2))
                .addField(AuditDiffFieldSpec.of("configValue", "参数键值", existing.getConfigValue(), newConfigValue, 3))
                .addField(AuditDiffFieldSpec.withEnum(
                        "configType", "参数类型", existing.getConfigType(), newConfigType, ConfigTypeEnum.class, 4
                ))
                .addField(AuditDiffFieldSpec.of("remark", "备注", existing.getRemark(), newRemark, 5))
                .build());
    }

    /**
     * 记录批量删除系统参数，拆分为 N 条同 {@code traceId} 审计记录。
     *
     * @param tenantId       所属工作租户主键
     * @param deletedConfigs 删除前捕获的系统参数列表
     */
    public void recordConfigsDelete(Long tenantId, List<SysConfig> deletedConfigs) {
        if (!isEnabled() || CollectionUtils.isEmpty(deletedConfigs)) {
            return;
        }
        for (SysConfig config : deletedConfigs) {
            if (config == null || config.getId() == null) {
                continue;
            }
            auditDiffService.record(AuditDiffCommand.builder()
                    .bizType(AuditDiffBizTypes.SYS_CONFIG)
                    .bizName(BIZ_NAME_CONFIG)
                    .bizId(String.valueOf(config.getId()))
                    .bizLabel(SystemAuditDiffLabelResolver.formatConfigLabel(config.getConfigName(), config.getConfigKey()))
                    .operateType(OperateTypeEnum.DELETE)
                    .tenantIdOverride(tenantId)
                    .putExtra(EXTRA_CONFIG_KEY, config.getConfigKey())
                    .addField(AuditDiffFieldSpec.of("configName", "参数名称", config.getConfigName(), null, 1))
                    .addField(AuditDiffFieldSpec.of("configKey", "参数键名", config.getConfigKey(), null, 2))
                    .addField(AuditDiffFieldSpec.of("configValue", "参数键值", config.getConfigValue(), null, 3))
                    .addField(AuditDiffFieldSpec.withEnum(
                            "configType", "参数类型", config.getConfigType(), null, ConfigTypeEnum.class, 4
                    ))
                    .addField(AuditDiffFieldSpec.of("remark", "备注", config.getRemark(), null, 5))
                    .build());
        }
    }

    // ==================== 9. sys_dict_type（字典类型，强锁 tenantIdOverride = 0L） ====================

    /**
     * 记录新增字典类型。
     *
     * @param created 新建字典类型实体
     */
    public void recordDictTypeCreate(SysDictType created) {
        if (!isEnabled() || created == null || created.getId() == null) {
            return;
        }
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_DICT_TYPE)
                .bizName(BIZ_NAME_DICT_TYPE)
                .bizId(String.valueOf(created.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatDictTypeLabel(created.getDictName(), created.getDictType()))
                .operateType(OperateTypeEnum.INSERT)
                .tenantIdOverride(SolidConstants.PLATFORM_TENANT_ID)
                .addField(AuditDiffFieldSpec.of("dictName", "字典名称", null, created.getDictName(), 1))
                .addField(AuditDiffFieldSpec.of("dictType", "字典类型", null, created.getDictType(), 2))
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", null, created.getStatus(), CommonStatusEnum.class, 3
                ))
                .addField(AuditDiffFieldSpec.of("remark", "备注", null, created.getRemark(), 4))
                .build());
    }

    /**
     * 记录修改字典类型（{@code dictType} 只读保持一致）。
     *
     * @param existing    变更前字典类型实体
     * @param newDictName 目标字典名称
     * @param newStatus   目标状态编码
     * @param newRemark   目标备注
     */
    public void recordDictTypeUpdate(SysDictType existing, String newDictName, Integer newStatus, String newRemark) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_DICT_TYPE)
                .bizName(BIZ_NAME_DICT_TYPE)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatDictTypeLabel(newDictName, existing.getDictType()))
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(SolidConstants.PLATFORM_TENANT_ID)
                .addField(AuditDiffFieldSpec.of("dictName", "字典名称", existing.getDictName(), newDictName, 1))
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", existing.getStatus(), newStatus, CommonStatusEnum.class, 2
                ))
                .addField(AuditDiffFieldSpec.of("remark", "备注", existing.getRemark(), newRemark, 3))
                .build());
    }

    /**
     * 记录字典类型启停状态切换。
     *
     * @param existing     变更前字典类型实体
     * @param targetStatus 目标状态编码
     */
    public void recordDictTypeStatusUpdate(SysDictType existing, Integer targetStatus) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_DICT_TYPE)
                .bizName(BIZ_NAME_DICT_TYPE)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatDictTypeLabel(existing.getDictName(), existing.getDictType()))
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(SolidConstants.PLATFORM_TENANT_ID)
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", existing.getStatus(), targetStatus, CommonStatusEnum.class, 1
                ))
                .build());
    }

    /**
     * 记录批量删除字典类型，拆分为 N 条同 {@code traceId} 审计记录。
     *
     * @param deletedTypes 删除前捕获的字典类型列表
     */
    public void recordDictTypesDelete(List<SysDictType> deletedTypes) {
        if (!isEnabled() || CollectionUtils.isEmpty(deletedTypes)) {
            return;
        }
        for (SysDictType type : deletedTypes) {
            if (type == null || type.getId() == null) {
                continue;
            }
            auditDiffService.record(AuditDiffCommand.builder()
                    .bizType(AuditDiffBizTypes.SYS_DICT_TYPE)
                    .bizName(BIZ_NAME_DICT_TYPE)
                    .bizId(String.valueOf(type.getId()))
                    .bizLabel(SystemAuditDiffLabelResolver.formatDictTypeLabel(type.getDictName(), type.getDictType()))
                    .operateType(OperateTypeEnum.DELETE)
                    .tenantIdOverride(SolidConstants.PLATFORM_TENANT_ID)
                    .addField(AuditDiffFieldSpec.of("dictName", "字典名称", type.getDictName(), null, 1))
                    .addField(AuditDiffFieldSpec.of("dictType", "字典类型", type.getDictType(), null, 2))
                    .addField(AuditDiffFieldSpec.withEnum(
                            "status", "状态", type.getStatus(), null, CommonStatusEnum.class, 3
                    ))
                    .addField(AuditDiffFieldSpec.of("remark", "备注", type.getRemark(), null, 4))
                    .build());
        }
    }

    // ==================== 10. sys_dict_data（字典数据，强锁 tenantIdOverride = 0L） ====================

    /**
     * 记录新增字典数据明细（互斥清除同组其他默认项不拆写同组子 Diff）。
     *
     * @param created 新建字典数据实体
     */
    public void recordDictDataCreate(SysDictData created) {
        if (!isEnabled() || created == null || created.getId() == null) {
            return;
        }
        AuditDiffCommand.Builder builder = AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_DICT_DATA)
                .bizName(BIZ_NAME_DICT_DATA)
                .bizId(String.valueOf(created.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatDictDataLabel(
                        created.getDictType(), created.getDictLabel(), created.getDictValue()
                ))
                .operateType(OperateTypeEnum.INSERT)
                .tenantIdOverride(SolidConstants.PLATFORM_TENANT_ID);
        appendDictDataFields(builder, null, created);
        auditDiffService.record(builder.build());
    }

    /**
     * 记录修改字典数据明细（互斥清除同组其他默认项不拆写同组子 Diff）。
     *
     * @param existing     变更前字典数据实体
     * @param newLabel     目标展示标签
     * @param newValue     目标字典键值
     * @param newTagType   目标回显样式
     * @param newCssClass  目标自定义样式
     * @param newSort      目标排序
     * @param newIsDefault 目标是否默认标记
     * @param newStatus    目标状态编码
     * @param newRemark    目标备注
     */
    public void recordDictDataUpdate(
            SysDictData existing,
            String newLabel,
            String newValue,
            String newTagType,
            String newCssClass,
            Integer newSort,
            Integer newIsDefault,
            Integer newStatus,
            String newRemark
    ) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        SysDictData target = new SysDictData();
        target.setId(existing.getId());
        target.setDictType(existing.getDictType());
        target.setDictLabel(newLabel);
        target.setDictValue(newValue);
        target.setTagType(newTagType);
        target.setCssClass(newCssClass);
        target.setSort(newSort);
        target.setIsDefault(newIsDefault);
        target.setStatus(newStatus);
        target.setRemark(newRemark);

        AuditDiffCommand.Builder builder = AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_DICT_DATA)
                .bizName(BIZ_NAME_DICT_DATA)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatDictDataLabel(
                        existing.getDictType(), newLabel, newValue
                ))
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(SolidConstants.PLATFORM_TENANT_ID);
        appendDictDataFields(builder, existing, target);
        auditDiffService.record(builder.build());
    }

    /**
     * 记录字典数据启停状态切换。
     *
     * @param existing     变更前字典数据实体
     * @param targetStatus 目标状态编码
     */
    public void recordDictDataStatusUpdate(SysDictData existing, Integer targetStatus) {
        if (!isEnabled() || existing == null || existing.getId() == null) {
            return;
        }
        auditDiffService.record(AuditDiffCommand.builder()
                .bizType(AuditDiffBizTypes.SYS_DICT_DATA)
                .bizName(BIZ_NAME_DICT_DATA)
                .bizId(String.valueOf(existing.getId()))
                .bizLabel(SystemAuditDiffLabelResolver.formatDictDataLabel(
                        existing.getDictType(), existing.getDictLabel(), existing.getDictValue()
                ))
                .operateType(OperateTypeEnum.UPDATE)
                .tenantIdOverride(SolidConstants.PLATFORM_TENANT_ID)
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态", existing.getStatus(), targetStatus, CommonStatusEnum.class, 1
                ))
                .build());
    }

    /**
     * 记录批量删除字典数据明细，拆分为 N 条同 {@code traceId} 审计记录。
     *
     * @param deletedList 删除前捕获的字典数据列表
     */
    public void recordDictDataDelete(List<SysDictData> deletedList) {
        if (!isEnabled() || CollectionUtils.isEmpty(deletedList)) {
            return;
        }
        for (SysDictData item : deletedList) {
            if (item == null || item.getId() == null) {
                continue;
            }
            AuditDiffCommand.Builder builder = AuditDiffCommand.builder()
                    .bizType(AuditDiffBizTypes.SYS_DICT_DATA)
                    .bizName(BIZ_NAME_DICT_DATA)
                    .bizId(String.valueOf(item.getId()))
                    .bizLabel(SystemAuditDiffLabelResolver.formatDictDataLabel(
                            item.getDictType(), item.getDictLabel(), item.getDictValue()
                    ))
                    .operateType(OperateTypeEnum.DELETE)
                    .tenantIdOverride(SolidConstants.PLATFORM_TENANT_ID);
            appendDictDataFields(builder, item, null);
            auditDiffService.record(builder.build());
        }
    }

    private static void appendDictDataFields(AuditDiffCommand.Builder builder, SysDictData oldData, SysDictData newData) {
        Integer oldDefault = oldData != null ? oldData.getIsDefault() : null;
        Integer newDefault = newData != null ? newData.getIsDefault() : null;
        builder.addField(AuditDiffFieldSpec.of(
                        "dictType", "字典类型",
                        oldData != null ? oldData.getDictType() : null,
                        newData != null ? newData.getDictType() : null,
                        1
                ))
                .addField(AuditDiffFieldSpec.of(
                        "dictLabel", "字典标签",
                        oldData != null ? oldData.getDictLabel() : null,
                        newData != null ? newData.getDictLabel() : null,
                        2
                ))
                .addField(AuditDiffFieldSpec.of(
                        "dictValue", "字典键值",
                        oldData != null ? oldData.getDictValue() : null,
                        newData != null ? newData.getDictValue() : null,
                        3
                ))
                .addField(AuditDiffFieldSpec.of(
                        "tagType", "标签样式",
                        oldData != null ? oldData.getTagType() : null,
                        newData != null ? newData.getTagType() : null,
                        4
                ))
                .addField(AuditDiffFieldSpec.of(
                        "cssClass", "扩展样式",
                        oldData != null ? oldData.getCssClass() : null,
                        newData != null ? newData.getCssClass() : null,
                        5
                ))
                .addField(AuditDiffFieldSpec.of(
                        "sort", "显示排序",
                        oldData != null ? oldData.getSort() : null,
                        newData != null ? newData.getSort() : null,
                        6
                ))
                .addField(AuditDiffFieldSpec.withDisplay(
                        "isDefault", "是否默认", oldDefault, newDefault,
                        SystemAuditDiffLabelResolver.formatFlagDisplay(oldDefault),
                        SystemAuditDiffLabelResolver.formatFlagDisplay(newDefault),
                        7
                ))
                .addField(AuditDiffFieldSpec.withEnum(
                        "status", "状态",
                        oldData != null ? oldData.getStatus() : null,
                        newData != null ? newData.getStatus() : null,
                        CommonStatusEnum.class, 8
                ))
                .addField(AuditDiffFieldSpec.of(
                        "remark", "备注",
                        oldData != null ? oldData.getRemark() : null,
                        newData != null ? newData.getRemark() : null,
                        9
                ));
    }

    // ==================== 内部辅助工具 ====================

    private static List<Long> filterVisibleExcludingPreserved(
            MenuLabelSnapshot snapshot,
            List<Long> rawIds,
            List<Long> preservedDisabledIds
    ) {
        List<Long> withoutPreserved = ExtensionMenuSupport.excludeIds(rawIds, preservedDisabledIds);
        return snapshot.filterVisibleMenuIds(withoutPreserved);
    }

    private static String resolveDistinctOldPasswordMarker(String oldHash, String newHash) {
        if (StringUtils.hasText(oldHash) && !Objects.equals(oldHash, newHash)) {
            return oldHash;
        }
        return DISTINCT_OLD_PWD_MARKER;
    }

    private static String resolveMapDisplay(Map<String, String> labels, String code) {
        if (!StringUtils.hasText(code)) {
            return null;
        }
        String trimmed = code.trim();
        String label = labels != null ? labels.get(trimmed) : null;
        return StringUtils.hasText(label) ? label : trimmed;
    }

    private static List<Long> singletonListIfPositive(Long id) {
        return id != null && id > 0L ? List.of(id) : Collections.emptyList();
    }

    private static List<Long> collectNonNullIds(Long first, Long second) {
        List<Long> ids = new ArrayList<>(2);
        if (first != null && first > 0L) {
            ids.add(first);
        }
        if (second != null && second > 0L) {
            ids.add(second);
        }
        return ids.isEmpty() ? Collections.emptyList() : ids;
    }

    private static List<Long> mergeIds(Collection<Long> left, Collection<Long> right) {
        if (CollectionUtils.isEmpty(left) && CollectionUtils.isEmpty(right)) {
            return Collections.emptyList();
        }
        Set<Long> merged = new LinkedHashSet<>();
        addAllIfNotEmpty(merged, left);
        addAllIfNotEmpty(merged, right);
        return merged.isEmpty() ? Collections.emptyList() : List.copyOf(merged);
    }

    private static void addAllIfNotEmpty(Set<Long> target, Collection<Long> source) {
        if (!CollectionUtils.isEmpty(source)) {
            for (Long id : source) {
                if (id != null && id > 0L) {
                    target.add(id);
                }
            }
        }
    }
}
