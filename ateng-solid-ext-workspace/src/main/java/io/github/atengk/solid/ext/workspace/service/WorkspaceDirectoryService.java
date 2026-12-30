package io.github.atengk.solid.ext.workspace.service;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.ext.workspace.request.WorkspaceColleaguePageQuery;
import io.github.atengk.solid.ext.workspace.result.ExtWorkspaceResultCode;
import io.github.atengk.solid.ext.workspace.support.ExtWorkspaceAccessSupport;
import io.github.atengk.solid.ext.workspace.support.ExtWorkspaceAccessSupport.WorkspaceActor;
import io.github.atengk.solid.system.api.dto.ColleagueCardDTO;
import io.github.atengk.solid.system.api.dto.ColleagueDirectoryQueryDTO;
import io.github.atengk.solid.system.api.dto.RecipientDeptOptionDTO;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;

import java.util.Collections;
import java.util.List;

/**
 * 全员只读脱敏同事通讯录服务：严格锁定调用人真实归属租户 {@code ownerTenantId}（无视超管跨租户观察态），
 * 委托 {@link RemoteRecipientService} 查询在职未删同事脱敏卡片与启用部门树，严禁泄露明文联系字段。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RequiredArgsConstructor
public class WorkspaceDirectoryService {

    private final RemoteRecipientService remoteRecipientService;
    private final ExtWorkspaceAccessSupport accessSupport;

    /**
     * 查询当前登录员工归属租户下的启用部门树轻量选项。
     *
     * @return 启用部门树列表（无数据时返回空集合）
     */
    public List<RecipientDeptOptionDTO> listActiveDepts() {
        WorkspaceActor actor = accessSupport.requireAuthenticatedOwner();
        List<RecipientDeptOptionDTO> depts = TenantContextHolder.runWithTenant(
                actor.ownerTenantId(),
                () -> remoteRecipientService.listActiveDeptOptions(actor.ownerTenantId())
        );
        return CollectionUtils.isEmpty(depts) ? Collections.emptyList() : depts;
    }

    /**
     * 分页查询归属租户在职未删同事脱敏卡片（分页上限夹逼至 {@code 100}）。
     *
     * @param query 分页与部门/关键字筛选参数
     * @return 脱敏同事卡片分页结果
     */
    public PageResult<ColleagueCardDTO> pageColleagues(WorkspaceColleaguePageQuery query) {
        WorkspaceActor actor = accessSupport.requireAuthenticatedOwner();
        long current = query != null && query.getCurrent() != null ? query.getCurrent() : 1L;
        long size = query != null && query.getSize() != null
                ? query.getSize()
                : ColleagueDirectoryQueryDTO.DEFAULT_PAGE_SIZE;

        ColleagueDirectoryQueryDTO queryDto = ColleagueDirectoryQueryDTO.builder()
                .tenantId(actor.ownerTenantId())
                .deptId(query != null ? query.getDeptId() : null)
                .keyword(query != null ? WorkspaceSyncValidator.trimToNull(query.getKeyword()) : null)
                .current(current)
                .size(size)
                .build();

        PageResult<ColleagueCardDTO> page = TenantContextHolder.runWithTenant(
                actor.ownerTenantId(),
                () -> remoteRecipientService.pageColleagueDirectory(queryDto)
        );
        return page != null ? page : PageResult.empty();
    }

    /**
     * 查询归属租户内单个在职未删同事的脱敏卡片详情，不存在、停用、离职或跨租户统一抛 {@code 130007}。
     *
     * @param userId 目标同事用户主键
     * @return 脱敏同事卡片
     */
    public ColleagueCardDTO getColleagueDetail(Long userId) {
        WorkspaceActor actor = accessSupport.requireAuthenticatedOwner();
        if (userId == null || userId <= 0L) {
            throw new BusinessException(ExtWorkspaceResultCode.WORKSPACE_COLLEAGUE_NOT_FOUND);
        }
        ColleagueCardDTO card = TenantContextHolder.runWithTenant(
                actor.ownerTenantId(),
                () -> remoteRecipientService.getColleagueCard(actor.ownerTenantId(), userId)
        );
        if (card == null) {
            throw new BusinessException(ExtWorkspaceResultCode.WORKSPACE_COLLEAGUE_NOT_FOUND);
        }
        return card;
    }
}
