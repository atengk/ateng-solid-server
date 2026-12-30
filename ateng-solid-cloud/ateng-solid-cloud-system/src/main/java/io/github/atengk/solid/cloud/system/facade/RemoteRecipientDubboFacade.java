package io.github.atengk.solid.cloud.system.facade;

import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.system.api.dto.ColleagueCardDTO;
import io.github.atengk.solid.system.api.dto.ColleagueDirectoryQueryDTO;
import io.github.atengk.solid.system.api.dto.RecipientDeptOptionDTO;
import io.github.atengk.solid.system.api.dto.RecipientRoleOptionDTO;
import io.github.atengk.solid.system.api.dto.RecipientUserDTO;
import io.github.atengk.solid.system.api.service.RemoteRecipientService;
import lombok.RequiredArgsConstructor;
import org.apache.dubbo.config.annotation.DubboService;

import java.util.List;

/**
 * 收件人与组织架构只读查询远程服务 Dubbo 3 Triple 薄门面，仅 1:1 委托至原生 {@link RemoteRecipientService} 实现。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@DubboService
@RequiredArgsConstructor
public class RemoteRecipientDubboFacade implements RemoteRecipientService {

    private final RemoteRecipientService remoteRecipientService;

    @Override
    public List<RecipientDeptOptionDTO> listActiveDeptOptions(Long tenantId) {
        return remoteRecipientService.listActiveDeptOptions(tenantId);
    }

    @Override
    public List<RecipientRoleOptionDTO> listActiveRoleOptions(Long tenantId) {
        return remoteRecipientService.listActiveRoleOptions(tenantId);
    }

    @Override
    public List<RecipientUserDTO> listActiveUserOptions(Long tenantId, String keyword, int limit) {
        return remoteRecipientService.listActiveUserOptions(tenantId, keyword, limit);
    }

    @Override
    public List<RecipientUserDTO> listUsersByIds(Long tenantId, List<Long> userIds) {
        return remoteRecipientService.listUsersByIds(tenantId, userIds);
    }

    @Override
    public List<Long> resolveActiveUserIdsByDeptIds(Long tenantId, List<Long> deptIds, int limit) {
        return remoteRecipientService.resolveActiveUserIdsByDeptIds(tenantId, deptIds, limit);
    }

    @Override
    public List<Long> resolveActiveUserIdsByRoleIds(Long tenantId, List<Long> roleIds, int limit) {
        return remoteRecipientService.resolveActiveUserIdsByRoleIds(tenantId, roleIds, limit);
    }

    @Override
    public List<Long> resolveActiveUserIdsByUserIds(Long tenantId, List<Long> userIds, int limit) {
        return remoteRecipientService.resolveActiveUserIdsByUserIds(tenantId, userIds, limit);
    }

    @Override
    public Long resolveDeptLeaderUserId(Long tenantId, Long deptId) {
        return remoteRecipientService.resolveDeptLeaderUserId(tenantId, deptId);
    }

    @Override
    public List<Long> resolveReportingLineLeaderIds(
            Long tenantId,
            Long userId,
            int maxDepth,
            boolean skipSelf,
            boolean skipEmptyUpward
    ) {
        return remoteRecipientService.resolveReportingLineLeaderIds(
                tenantId, userId, maxDepth, skipSelf, skipEmptyUpward
        );
    }

    @Override
    public PageResult<ColleagueCardDTO> pageColleagueDirectory(ColleagueDirectoryQueryDTO query) {
        return remoteRecipientService.pageColleagueDirectory(query);
    }

    @Override
    public ColleagueCardDTO getColleagueCard(Long tenantId, Long userId) {
        return remoteRecipientService.getColleagueCard(tenantId, userId);
    }
}
