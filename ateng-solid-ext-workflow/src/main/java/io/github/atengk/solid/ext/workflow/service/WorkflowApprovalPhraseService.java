package io.github.atengk.solid.ext.workflow.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import io.github.atengk.solid.ext.workflow.entity.ExtWfApprovalPhrase;
import io.github.atengk.solid.ext.workflow.mapper.ExtWfApprovalPhraseMapper;
import io.github.atengk.solid.ext.workflow.request.WorkflowApprovalPhraseSaveRequest;
import io.github.atengk.solid.ext.workflow.support.WorkflowContextSupport;
import io.github.atengk.solid.ext.workflow.support.WorkflowOperatorContext;
import io.github.atengk.solid.ext.workflow.vo.WorkflowApprovalPhraseListVO;
import io.github.atengk.solid.ext.workflow.vo.WorkflowApprovalPhraseVO;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

/**
 * 审批工作流个人常用审批语管理服务（严格拦截观察态、强隔离本人数据、单用户上限 20 条，并附带只读内置短语）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RequiredArgsConstructor
public class WorkflowApprovalPhraseService {

    /**
     * 单用户允许维护的个人常用审批语数量上限
     */
    public static final int MAX_PHRASES_PER_USER = 20;

    private static final int MAX_CONTENT_LENGTH = 200;

    /**
     * 系统内置只读默认审批短语集合
     */
    public static final List<String> BUILT_IN_PHRASES = List.of(
            "同意",
            "已阅，同意",
            "请按流程办理",
            "同意，请相关部门跟进",
            "情况属实，同意",
            "请补充说明材料后重新提交"
    );

    private final ExtWfApprovalPhraseMapper phraseMapper;

    /**
     * 查询内置默认短语与当前登录人自定义常用审批语列表（拦截跨租户观察态）。
     *
     * @param operator 当前操作人与租户上下文
     * @return 常用审批语聚合视图
     */
    public WorkflowApprovalPhraseListVO listPhrases(WorkflowOperatorContext operator) {
        operator.assertNotObservationForPersonalAction();
        Long tenantId = operator.ownerTenantId();
        Long userId = operator.userId();

        List<ExtWfApprovalPhrase> records = TenantContextHolder.runWithTenant(tenantId, () ->
                phraseMapper.selectList(
                        Wrappers.<ExtWfApprovalPhrase>lambdaQuery()
                                .eq(ExtWfApprovalPhrase::getTenantId, tenantId)
                                .eq(ExtWfApprovalPhrase::getUserId, userId)
                                .orderByAsc(ExtWfApprovalPhrase::getSort)
                                .orderByAsc(ExtWfApprovalPhrase::getId)
                )
        );
        List<WorkflowApprovalPhraseVO> custom = CollectionUtils.isEmpty(records)
                ? Collections.emptyList()
                : records.stream().map(WorkflowApprovalPhraseService::toVO).toList();
        return WorkflowApprovalPhraseListVO.builder()
                .builtInPhrases(BUILT_IN_PHRASES)
                .customPhrases(custom)
                .build();
    }

    /**
     * 新增个人常用审批语（拦截观察态，单用户达到 20 条上限抛 {@code 120029}）。
     *
     * @param operator 当前操作人与租户上下文
     * @param request  新增请求参数
     * @return 创建成功的常用语视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WorkflowApprovalPhraseVO createPhrase(
            WorkflowOperatorContext operator,
            WorkflowApprovalPhraseSaveRequest request
    ) {
        operator.assertNotObservationForPersonalAction();
        String content = requireValidContent(request);
        int sort = normalizeSort(request.getSort());
        Long tenantId = operator.ownerTenantId();
        Long userId = operator.userId();

        return TenantContextHolder.runWithTenant(tenantId, () -> {
            Long existingCount = phraseMapper.selectCount(
                    Wrappers.<ExtWfApprovalPhrase>lambdaQuery()
                            .eq(ExtWfApprovalPhrase::getTenantId, tenantId)
                            .eq(ExtWfApprovalPhrase::getUserId, userId)
            );
            if (existingCount != null && existingCount >= MAX_PHRASES_PER_USER) {
                throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_APPROVAL_PHRASE_LIMIT_EXCEEDED);
            }

            LocalDateTime now = LocalDateTime.now(WorkflowContextSupport.SHANGHAI_ZONE);
            ExtWfApprovalPhrase entity = new ExtWfApprovalPhrase();
            entity.setTenantId(tenantId);
            entity.setUserId(userId);
            entity.setContent(content);
            entity.setSort(sort);
            entity.setCreateTime(now);
            entity.setUpdateTime(now);
            phraseMapper.insert(entity);
            return toVO(entity);
        });
    }

    /**
     * 修改本人名下的常用审批语（拦截观察态，不存在或越权操作他人记录抛 {@code 120028}）。
     *
     * @param operator 当前操作人与租户上下文
     * @param phraseId 常用语主键
     * @param request  更新请求参数
     * @return 更新后的常用语视图
     */
    @Transactional(rollbackFor = Exception.class)
    public WorkflowApprovalPhraseVO updatePhrase(
            WorkflowOperatorContext operator,
            Long phraseId,
            WorkflowApprovalPhraseSaveRequest request
    ) {
        operator.assertNotObservationForPersonalAction();
        if (phraseId == null || phraseId <= 0L) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_APPROVAL_PHRASE_NOT_FOUND);
        }
        String content = requireValidContent(request);
        Long tenantId = operator.ownerTenantId();
        Long userId = operator.userId();

        return TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtWfApprovalPhrase existing = phraseMapper.selectOne(
                    Wrappers.<ExtWfApprovalPhrase>lambdaQuery()
                            .eq(ExtWfApprovalPhrase::getId, phraseId)
                            .eq(ExtWfApprovalPhrase::getTenantId, tenantId)
                            .eq(ExtWfApprovalPhrase::getUserId, userId)
            );
            if (existing == null) {
                throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_APPROVAL_PHRASE_NOT_FOUND);
            }

            int nextSort = request.getSort() != null ? normalizeSort(request.getSort()) : normalizeSort(existing.getSort());
            LocalDateTime now = LocalDateTime.now(WorkflowContextSupport.SHANGHAI_ZONE);
            int affected = phraseMapper.update(
                    null,
                    Wrappers.<ExtWfApprovalPhrase>lambdaUpdate()
                            .eq(ExtWfApprovalPhrase::getId, phraseId)
                            .eq(ExtWfApprovalPhrase::getTenantId, tenantId)
                            .eq(ExtWfApprovalPhrase::getUserId, userId)
                            .set(ExtWfApprovalPhrase::getContent, content)
                            .set(ExtWfApprovalPhrase::getSort, nextSort)
                            .set(ExtWfApprovalPhrase::getUpdateTime, now)
            );
            if (affected <= 0) {
                throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_APPROVAL_PHRASE_NOT_FOUND);
            }
            existing.setContent(content);
            existing.setSort(nextSort);
            existing.setUpdateTime(now);
            return toVO(existing);
        });
    }

    /**
     * 物理删除本人名下的常用审批语（拦截观察态，不存在或越权操作他人记录抛 {@code 120028}）。
     *
     * @param operator 当前操作人与租户上下文
     * @param phraseId 常用语主键
     */
    @Transactional(rollbackFor = Exception.class)
    public void deletePhrase(WorkflowOperatorContext operator, Long phraseId) {
        operator.assertNotObservationForPersonalAction();
        if (phraseId == null || phraseId <= 0L) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_APPROVAL_PHRASE_NOT_FOUND);
        }
        Long tenantId = operator.ownerTenantId();
        Long userId = operator.userId();

        int deleted = TenantContextHolder.runWithTenant(tenantId, () ->
                phraseMapper.delete(
                        Wrappers.<ExtWfApprovalPhrase>lambdaQuery()
                                .eq(ExtWfApprovalPhrase::getId, phraseId)
                                .eq(ExtWfApprovalPhrase::getTenantId, tenantId)
                                .eq(ExtWfApprovalPhrase::getUserId, userId)
                )
        );
        if (deleted <= 0) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_APPROVAL_PHRASE_NOT_FOUND);
        }
    }

    /**
     * 物理清理被删除员工在指定租户下的个人常用审批语（由 {@code UserDeletedEvent} 监听器调用）。
     *
     * @param tenantId 租户主键
     * @param userIds  被删除用户主键列表
     * @return 实际删除条数
     */
    public int deletePhrasesForUsers(Long tenantId, List<Long> userIds) {
        if (tenantId == null || CollectionUtils.isEmpty(userIds)) {
            return 0;
        }
        List<Long> validIds = userIds.stream()
                .filter(id -> id != null && id > 0L)
                .distinct()
                .toList();
        if (validIds.isEmpty()) {
            return 0;
        }
        return TenantContextHolder.runWithTenant(tenantId, () ->
                phraseMapper.delete(
                        Wrappers.<ExtWfApprovalPhrase>lambdaQuery()
                                .eq(ExtWfApprovalPhrase::getTenantId, tenantId)
                                .in(ExtWfApprovalPhrase::getUserId, validIds)
                )
        );
    }

    private static String requireValidContent(WorkflowApprovalPhraseSaveRequest request) {
        if (request == null) {
            throw new BusinessException(ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID, "常用审批语参数不能为空");
        }
        String content = WorkflowContextSupport.trimToNull(request.getContent());
        if (content == null || content.length() > MAX_CONTENT_LENGTH) {
            throw new BusinessException(
                    ExtWorkflowResultCode.WORKFLOW_PARAM_INVALID,
                    "常用审批语内容不能为空且长度不能超过 " + MAX_CONTENT_LENGTH + " 个字符"
            );
        }
        return content;
    }

    private static int normalizeSort(Integer rawSort) {
        if (rawSort == null) {
            return 0;
        }
        return Math.max(0, Math.min(rawSort, 9999));
    }

    private static WorkflowApprovalPhraseVO toVO(ExtWfApprovalPhrase entity) {
        return WorkflowApprovalPhraseVO.builder()
                .id(entity.getId())
                .content(entity.getContent())
                .sort(entity.getSort() != null ? entity.getSort() : 0)
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }
}
