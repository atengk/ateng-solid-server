package io.github.atengk.solid.system.api.service;

import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.system.api.dto.ColleagueCardDTO;
import io.github.atengk.solid.system.api.dto.ColleagueDirectoryQueryDTO;
import io.github.atengk.solid.system.api.dto.RecipientDeptOptionDTO;
import io.github.atengk.solid.system.api.dto.RecipientRoleOptionDTO;
import io.github.atengk.solid.system.api.dto.RecipientUserDTO;

import java.util.List;

/**
 * 收件人与组织架构只读查询及有界人群展开跨模块远程契约（供通知公告等扩展域消费）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
public interface RemoteRecipientService {

    /**
     * 查询指定租户下处于正常启用状态的部门树轻量选项（零敏感联系字段）。
     *
     * @param tenantId 显式定界的租户主键，不可为 {@code null}
     * @return 部门树选项列表；无匹配时保底返回空集合
     */
    List<RecipientDeptOptionDTO> listActiveDeptOptions(Long tenantId);

    /**
     * 查询指定租户下处于正常启用状态的角色轻量选项（非平台租户自动隐藏 {@code super_admin}）。
     *
     * @param tenantId 显式定界的租户主键，不可为 {@code null}
     * @return 角色选项列表；无匹配时保底返回空集合
     */
    List<RecipientRoleOptionDTO> listActiveRoleOptions(Long tenantId);

    /**
     * 按可选关键字检索指定租户内正常启用且未删除用户的非敏感展示选项，按 {@code limit} 上限截断。
     *
     * @param tenantId 显式定界的租户主键，不可为 {@code null}
     * @param keyword  账号或昵称模糊关键字（可为空）
     * @param limit    最大返回条数上限（小于等于 0 时按空集合返回，服务端并施加上界保护）
     * @return 非敏感用户选项列表；无匹配时保底返回空集合
     */
    List<RecipientUserDTO> listActiveUserOptions(Long tenantId, String keyword, int limit);

    /**
     * 按用户主键列表批量查询指定租户下用户的非敏感展示摘要（供历史回执姓名回显，不包含手机号与邮箱）。
     *
     * @param tenantId 显式定界的租户主键，不可为 {@code null}
     * @param userIds  用户主键列表
     * @return 用户展示摘要列表；入参为空或无匹配时保底返回空集合
     */
    List<RecipientUserDTO> listUsersByIds(Long tenantId, List<Long> userIds);

    /**
     * 按部门主键列表（自动递归包含正常启用且未删除的下级子孙部门）有界展开指定租户内正常在职未删用户主键集合。
     *
     * @param tenantId 显式定界的租户主键，不可为 {@code null}
     * @param deptIds  目标部门主键列表
     * @param limit    数据库层截断返回的最大条数上限（常传 {@code maxTargetUsers + 1} 用于 Fail-Fast 判超）
     * @return 去重后的有效用户主键列表（最多返回 {@code limit} 条）；入参为空或无匹配时返回空集合
     */
    List<Long> resolveActiveUserIdsByDeptIds(Long tenantId, List<Long> deptIds, int limit);

    /**
     * 按角色主键列表（仅纳入未删除且正常启用的角色）有界展开指定租户内正常在职未删用户主键集合。
     *
     * @param tenantId 显式定界的租户主键，不可为 {@code null}
     * @param roleIds  目标角色主键列表
     * @param limit    数据库层截断返回的最大条数上限（常传 {@code maxTargetUsers + 1} 用于 Fail-Fast 判超）
     * @return 去重后的有效用户主键列表（最多返回 {@code limit} 条）；入参为空或无匹配时返回空集合
     */
    List<Long> resolveActiveUserIdsByRoleIds(Long tenantId, List<Long> roleIds, int limit);

    /**
     * 校验并过滤指定租户内处于正常启用且未删除状态的用户主键集合（去重保序），并按 {@code limit} 截断。
     *
     * @param tenantId 显式定界的租户主键，不可为 {@code null}
     * @param userIds  候选用户主键列表
     * @param limit    最大返回条数上限
     * @return 去重且合法有效的用户主键列表（最多返回 {@code limit} 条）；入参为空或无匹配时返回空集合
     */
    List<Long> resolveActiveUserIdsByUserIds(Long tenantId, List<Long> userIds, int limit);

    /**
     * 解析指定租户内某个部门当前的有效负责人用户主键（校验部门启用未删且负责人用户启用未删、归属同租户）。
     *
     * @param tenantId 显式定界的租户主键，不可为 {@code null}
     * @param deptId   目标部门主键，不可为 {@code null}
     * @return 合法在职负责人用户主键；部门/负责人不存在、已停用或已删除时返回 {@code null}
     */
    Long resolveDeptLeaderUserId(Long tenantId, Long deptId);

    /**
     * 解析指定用户所属部门起算的连续汇报线部门负责人有序列表（由近及远逐级上溯祖先部门）。
     *
     * @param tenantId        显式定界的租户主键，不可为 {@code null}
     * @param userId          起始用户主键（通常为流程发起人），不可为 {@code null}
     * @param maxDepth        最多解析返回的上级层级数（小于等于 0 返回空列表，服务端限制上界不超过 10）
     * @param skipSelf        若部门负责人恰好为 {@code userId} 本人，是否自动跳过并继续向父部门上溯
     * @param skipEmptyUpward 当某级部门未设负责人或负责人已停用/离职时，是否跳过该级继续向更高层祖先部门递补；
     *                        为 {@code false} 时若遇中间部门有效负责人缺失则停止继续上溯
     * @return 去重且按汇报层级从低到高排序的有效负责人用户主键列表（均校验同租户在职未删；无匹配返回空集合）
     */
    List<Long> resolveReportingLineLeaderIds(Long tenantId, Long userId, int maxDepth,
                                             boolean skipSelf, boolean skipEmptyUpward);

    /**
     * 分页查询指定租户内面向全员只读开放的在职未删同事卡片（显式绕开 {@code @DataScope}，联系字段已在服务层强制脱敏）。
     *
     * @param query 同事通讯录分页与筛选查询条件（{@code tenantId} 为空时直接返回空分页）
     * @return 脱敏同事卡片分页结果
     */
    PageResult<ColleagueCardDTO> pageColleagueDirectory(ColleagueDirectoryQueryDTO query);

    /**
     * 查询指定租户内单个在职未删同事的脱敏卡片详情（显式绕开 {@code @DataScope}，联系字段已在服务层强制脱敏）。
     *
     * @param tenantId 显式定界的租户主键，不可为 {@code null}
     * @param userId   目标同事用户主键，不可为 {@code null}
     * @return 脱敏同事卡片；用户不存在、已停用、已软删或不属于目标租户时返回 {@code null}
     */
    ColleagueCardDTO getColleagueCard(Long tenantId, Long userId);
}
