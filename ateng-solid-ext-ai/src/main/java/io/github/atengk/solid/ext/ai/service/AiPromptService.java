package io.github.atengk.solid.ext.ai.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.ai.entity.ExtAiPrompt;
import io.github.atengk.solid.ext.ai.enums.AiPromptLabel;
import io.github.atengk.solid.ext.ai.enums.ExtAiResultCode;
import io.github.atengk.solid.ext.ai.mapper.ExtAiPromptMapper;
import io.github.atengk.solid.ext.ai.request.AiPromptCloneRequest;
import io.github.atengk.solid.ext.ai.request.AiPromptCreateRequest;
import io.github.atengk.solid.ext.ai.request.AiPromptPageQuery;
import io.github.atengk.solid.ext.ai.request.AiPromptPromoteRequest;
import io.github.atengk.solid.ext.ai.request.AiPromptUpdateRequest;
import io.github.atengk.solid.ext.ai.request.AiPromptVariableSchema;
import io.github.atengk.solid.ext.ai.support.AiContextSupport;
import io.github.atengk.solid.ext.ai.support.AiOperatorContext;
import io.github.atengk.solid.ext.ai.support.ExtAiCacheCoordinator;
import io.github.atengk.solid.ext.ai.vo.AiPromptOptionVO;
import io.github.atengk.solid.ext.ai.vo.AiPromptPageItemVO;
import io.github.atengk.solid.ext.ai.vo.AiPromptVersionVO;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 单表多行版本化提示词引擎服务（支持递增版本、唯一 {@code PROD} 切流与历史回滚、草稿物理删、引用删空保护、平台模板克隆及集群刷新）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@RequiredArgsConstructor
public class AiPromptService {

    private static final TypeReference<List<AiPromptVariableSchema>> VAR_SCHEMA_LIST_TYPE = new TypeReference<>() {
    };

    private final ExtAiPromptMapper promptMapper;
    private final ObjectMapper objectMapper;
    private final ExtAiCacheCoordinator cacheCoordinator;

    /**
     * 按 {@code (tenantId, promptCode)} 聚合分页查询当前工作租户可见提示词组及当前生效版本摘要。
     *
     * @param query    分页与筛选参数
     * @param operator 当前操作人上下文
     * @return 标准分页结果
     */
    public PageResult<AiPromptPageItemVO> pagePrompts(AiPromptPageQuery query, AiOperatorContext operator) {
        AiPromptPageQuery safeQuery = query != null ? query : new AiPromptPageQuery();
        long current = Math.max(1L, safeQuery.getCurrent());
        long size = Math.min(100L, Math.max(1L, safeQuery.getSize()));
        Long workTenantId = operator.workTenantId();

        LambdaQueryWrapper<ExtAiPrompt> wrapper = Wrappers.lambdaQuery();
        applySourceScopeFilter(wrapper, workTenantId, safeQuery.getSourceScope());
        AiContextSupport.applyContainsLike(wrapper, ExtAiPrompt::getPromptCode, safeQuery.getPromptCode());
        AiContextSupport.applyContainsLike(wrapper, ExtAiPrompt::getPromptName, safeQuery.getPromptName());
        AiContextSupport.applyContainsLike(wrapper, ExtAiPrompt::getCategory, safeQuery.getCategory());
        wrapper.orderByDesc(ExtAiPrompt::getTenantId)
                .orderByAsc(ExtAiPrompt::getPromptCode)
                .orderByDesc(ExtAiPrompt::getVersionNo);

        List<ExtAiPrompt> allRows = TenantContextHolder.runWithoutTenant(() -> promptMapper.selectList(wrapper));
        if (CollectionUtils.isEmpty(allRows)) {
            return PageResult.empty(current, size);
        }

        // 1. 按 (tenantId, promptCode) 聚合同编码版本组并选出生效代表版本
        Map<PromptGroupKey, List<ExtAiPrompt>> grouped = new LinkedHashMap<>();
        for (ExtAiPrompt row : allRows) {
            PromptGroupKey key = new PromptGroupKey(row.getTenantId(), row.getPromptCode());
            grouped.computeIfAbsent(key, ignored -> new ArrayList<>()).add(row);
        }

        List<AiPromptPageItemVO> aggregated = new ArrayList<>(grouped.size());
        for (List<ExtAiPrompt> versions : grouped.values()) {
            ExtAiPrompt active = pickRepresentativeVersion(versions);
            if (safeQuery.getStatus() != null && !safeQuery.getStatus().equals(active.getStatus())) {
                continue;
            }
            aggregated.add(toPageItemVO(active, versions.size(), operator));
        }

        aggregated.sort(Comparator
                .comparing(AiPromptPageItemVO::getTenantId, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(AiPromptPageItemVO::getUpdateTime, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(AiPromptPageItemVO::getPromptCode, Comparator.nullsLast(String::compareTo)));

        long total = aggregated.size();
        int fromIdx = (int) Math.min((current - 1L) * size, total);
        int toIdx = (int) Math.min(fromIdx + size, total);
        List<AiPromptPageItemVO> slice = aggregated.subList(fromIdx, toIdx);
        long pages = size <= 0L ? 0L : (total + size - 1L) / size;
        return PageResult.of(slice, total, current, size, pages);
    }

    /**
     * 查询指定提示词编码的全部历史版本（按 {@code versionNo} 倒序）。
     *
     * @param promptCode     提示词编码
     * @param platformShared 是否明确指定查询平台共享编码（为空时优先查本租户，未命中再回落平台共享）
     * @param operator       当前操作人上下文
     * @return 版本列表视图
     */
    public List<AiPromptVersionVO> listVersions(
            String promptCode,
            Boolean platformShared,
            AiOperatorContext operator
    ) {
        String safeCode = AiContextSupport.requireValidCode(promptCode, "提示词编码");
        Long workTenantId = operator.workTenantId();

        List<ExtAiPrompt> rows;
        if (Boolean.TRUE.equals(platformShared)) {
            rows = queryVersionsByTenant(SolidConstants.PLATFORM_TENANT_ID, safeCode, true);
        } else if (Boolean.FALSE.equals(platformShared)) {
            rows = queryVersionsByTenant(workTenantId, safeCode, false);
        } else {
            rows = queryVersionsByTenant(workTenantId, safeCode, false);
            if (CollectionUtils.isEmpty(rows) && !SolidConstants.PLATFORM_TENANT_ID.equals(workTenantId)) {
                rows = queryVersionsByTenant(SolidConstants.PLATFORM_TENANT_ID, safeCode, true);
            }
        }
        if (CollectionUtils.isEmpty(rows)) {
            throw new BusinessException(ExtAiResultCode.AI_PROMPT_NOT_FOUND);
        }
        return rows.stream().map(row -> toVersionVO(row, operator)).toList();
    }

    /**
     * 查询当前工作租户可用于助手绑定的启用提示词编码下拉选项（本租户与平台共享启用项）。
     *
     * @param operator 当前操作人上下文
     * @return 可选提示词选项列表
     */
    public List<AiPromptOptionVO> listOptions(AiOperatorContext operator) {
        Long workTenantId = operator.workTenantId();
        LambdaQueryWrapper<ExtAiPrompt> wrapper = Wrappers.lambdaQuery();
        applySourceScopeFilter(wrapper, workTenantId, AiContextSupport.SOURCE_SCOPE_ALL);
        wrapper.eq(ExtAiPrompt::getStatus, 0)
                .orderByDesc(ExtAiPrompt::getTenantId)
                .orderByAsc(ExtAiPrompt::getPromptCode)
                .orderByDesc(ExtAiPrompt::getVersionNo);

        List<ExtAiPrompt> rows = TenantContextHolder.runWithoutTenant(() -> promptMapper.selectList(wrapper));
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptyList();
        }
        Map<String, List<ExtAiPrompt>> byCode = new LinkedHashMap<>();
        for (ExtAiPrompt row : rows) {
            byCode.computeIfAbsent(row.getPromptCode(), ignored -> new ArrayList<>()).add(row);
        }
        List<AiPromptOptionVO> options = new ArrayList<>(byCode.size());
        for (List<ExtAiPrompt> versions : byCode.values()) {
            ExtAiPrompt rep = pickRepresentativeVersion(versions);
            options.add(AiPromptOptionVO.builder()
                    .promptCode(rep.getPromptCode())
                    .promptName(rep.getPromptName())
                    .category(rep.getCategory())
                    .activeLabel(rep.getLabel())
                    .activeVersionNo(rep.getVersionNo())
                    .platformShared(Integer.valueOf(1).equals(rep.getPlatformShared()))
                    .shared(isPlatformSharedRow(rep))
                    .build());
        }
        return options;
    }

    /**
     * 创建提示词首个版本或为本租户既有编码追加下一个递增版本号（{@code SELECT ... FOR UPDATE} 行锁并发安全）。
     *
     * @param request  新建请求体
     * @param operator 当前操作人上下文
     * @return 新建版本详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public AiPromptVersionVO createPrompt(AiPromptCreateRequest request, AiOperatorContext operator) {
        Long workTenantId = operator.workTenantId();
        String safeCode = AiContextSupport.requireValidCode(request.getPromptCode(), "提示词编码");
        String safeName = AiContextSupport.requireNonBlankText(request.getPromptName(), 120, "提示词名称");
        AiPromptLabel targetLabel = parseLabelOrDefault(request.getLabel(), AiPromptLabel.DRAFT);

        boolean shareFlag = Boolean.TRUE.equals(request.getPlatformShared());
        if (shareFlag && !operator.isPlatformNonObserving()) {
            throw new BusinessException(
                    ExtAiResultCode.AI_PLATFORM_PROMPT_READONLY,
                    "仅平台零租户非观察态允许设置平台共享提示词"
            );
        }

        // 1. 行锁锁定同 (tenantId, promptCode) 版本组，原子计算递增版本号并维系唯一 PROD/CANARY
        List<ExtAiPrompt> lockedRows = promptMapper.lockByTenantAndCode(workTenantId, safeCode);
        int maxVersion = 0;
        boolean groupPlatformShared = shareFlag;
        for (ExtAiPrompt row : lockedRows) {
            if (row.getVersionNo() != null && row.getVersionNo() > maxVersion) {
                maxVersion = row.getVersionNo();
            }
            if (Integer.valueOf(1).equals(row.getPlatformShared())) {
                groupPlatformShared = true;
            }
            if ((targetLabel == AiPromptLabel.PROD || targetLabel == AiPromptLabel.CANARY)
                    && targetLabel.name().equals(row.getLabel())) {
                row.setLabel(AiPromptLabel.DRAFT.name());
                TenantContextHolder.runWithTenant(workTenantId, () -> promptMapper.updateById(row));
            }
        }
        if (shareFlag && !operator.isPlatformNonObserving()) {
            throw new BusinessException(ExtAiResultCode.AI_PLATFORM_PROMPT_READONLY);
        }

        ExtAiPrompt entity = new ExtAiPrompt();
        entity.setTenantId(workTenantId);
        entity.setPromptCode(safeCode);
        entity.setPromptName(safeName);
        entity.setCategory(AiContextSupport.trimToNull(request.getCategory()));
        entity.setVersionNo(maxVersion + 1);
        entity.setLabel(targetLabel.name());
        entity.setContent(requireContent(request.getContent()));
        entity.setVariablesSchemaJson(serializeVariablesSchema(request.getVariablesSchema()));
        entity.setPlatformShared(groupPlatformShared ? 1 : 0);
        entity.setStatus(resolveStatus(request.getStatus(), request.getEnabled(), 0));
        entity.setRemark(AiContextSupport.trimToNull(request.getRemark()));

        try {
            TenantContextHolder.runWithTenant(workTenantId, () -> promptMapper.insert(entity));
        } catch (DuplicateKeyException ex) {
            throw new BusinessException(CommonResultCode.CONFLICT, "提示词版本号冲突，请重试", ex);
        }

        cacheCoordinator.evictPromptAfterCommit(
                String.valueOf(workTenantId), safeCode, Integer.valueOf(1).equals(entity.getPlatformShared())
        );
        return toVersionVO(requireVersionById(entity.getId(), workTenantId), operator);
    }

    /**
     * 编辑指定提示词版本（{@code DRAFT}/{@code CANARY} 支持改正文与元数据；{@code PROD} 禁止就地改正文防漂移；平台模板对普通租户只读）。
     *
     * @param id       提示词版本主键
     * @param request  更新请求体
     * @param operator 当前操作人上下文
     * @return 更新后的版本详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public AiPromptVersionVO updatePrompt(Long id, AiPromptUpdateRequest request, AiOperatorContext operator) {
        ExtAiPrompt existing = requireManageablePrompt(id, operator);

        if (request.getContent() != null) {
            String incomingContent = requireContent(request.getContent());
            if (AiPromptLabel.PROD.name().equals(existing.getLabel())
                    && !incomingContent.equals(existing.getContent())) {
                throw new BusinessException(
                        CommonResultCode.BAD_REQUEST,
                        "已发布生产版本(PROD)禁止原地覆盖正文，请新建草稿版本后发版切流"
                );
            }
            existing.setContent(incomingContent);
        }
        if (StringUtils.hasText(request.getPromptName())) {
            existing.setPromptName(AiContextSupport.requireNonBlankText(request.getPromptName(), 120, "提示词名称"));
        }
        if (request.getCategory() != null) {
            existing.setCategory(AiContextSupport.trimToNull(request.getCategory()));
        }
        if (request.getVariablesSchema() != null) {
            existing.setVariablesSchemaJson(serializeVariablesSchema(request.getVariablesSchema()));
        }
        if (request.getStatus() != null || request.getEnabled() != null) {
            existing.setStatus(resolveStatus(request.getStatus(), request.getEnabled(), existing.getStatus()));
        }
        if (request.getRemark() != null) {
            existing.setRemark(AiContextSupport.trimToNull(request.getRemark()));
        }

        TenantContextHolder.runWithTenant(existing.getTenantId(), () -> promptMapper.updateById(existing));
        cacheCoordinator.evictPromptAfterCommit(
                String.valueOf(existing.getTenantId()),
                existing.getPromptCode(),
                isPlatformSharedRow(existing)
        );
        return toVersionVO(requireVersionById(id, operator.workTenantId()), operator);
    }

    /**
     * 一键将指定草稿或历史版本提升切流为唯一 {@code PROD}（或 {@code CANARY}），原生效版本自动安全退为历史草稿行。
     *
     * @param id       目标版本主键
     * @param request  切流请求体
     * @param operator 当前操作人上下文
     * @return 切流后的版本详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public AiPromptVersionVO promotePrompt(Long id, AiPromptPromoteRequest request, AiOperatorContext operator) {
        ExtAiPrompt target = requireManageablePrompt(id, operator);
        AiPromptLabel targetLabel = parseLabelOrDefault(
                request != null ? request.getTargetLabel() : null, AiPromptLabel.PROD
        );
        if (targetLabel == AiPromptLabel.DRAFT) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "发版切流目标标签只能为 PROD 或 CANARY");
        }

        Long tenantId = target.getTenantId();
        String promptCode = target.getPromptCode();
        List<ExtAiPrompt> lockedRows = promptMapper.lockByTenantAndCode(tenantId, promptCode);
        ExtAiPrompt lockedTarget = null;
        for (ExtAiPrompt row : lockedRows) {
            if (row.getId().equals(id)) {
                lockedTarget = row;
            } else if (targetLabel.name().equals(row.getLabel())) {
                row.setLabel(AiPromptLabel.DRAFT.name());
                TenantContextHolder.runWithTenant(tenantId, () -> promptMapper.updateById(row));
            }
        }
        if (lockedTarget == null) {
            throw new BusinessException(ExtAiResultCode.AI_PROMPT_NOT_FOUND);
        }

        lockedTarget.setLabel(targetLabel.name());
        lockedTarget.setStatus(0);
        if (request != null && request.getRemark() != null) {
            lockedTarget.setRemark(AiContextSupport.trimToNull(request.getRemark()));
        }
        ExtAiPrompt toUpdate = lockedTarget;
        TenantContextHolder.runWithTenant(tenantId, () -> promptMapper.updateById(toUpdate));

        cacheCoordinator.evictPromptAfterCommit(
                String.valueOf(tenantId), promptCode, isPlatformSharedRow(lockedTarget)
        );
        return toVersionVO(requireVersionById(id, operator.workTenantId()), operator);
    }

    /**
     * 从平台共享提示词一键克隆为当前工作租户的独立版本副本（默认生成 {@code v1}）。
     *
     * @param sourceId 平台共享提示词行主键
     * @param request  克隆请求参数（可空）
     * @param operator 当前操作人上下文
     * @return 克隆后在本租户新建的版本详情视图
     */
    @Transactional(rollbackFor = Exception.class)
    public AiPromptVersionVO clonePrompt(Long sourceId, AiPromptCloneRequest request, AiOperatorContext operator) {
        Long workTenantId = operator.workTenantId();
        ExtAiPrompt source = requireVisiblePrompt(sourceId, workTenantId);

        String targetCode = request != null && StringUtils.hasText(request.getTargetPromptCode())
                ? AiContextSupport.requireValidCode(request.getTargetPromptCode(), "目标提示词编码")
                : source.getPromptCode();
        String targetName = request != null && StringUtils.hasText(request.getTargetPromptName())
                ? AiContextSupport.requireNonBlankText(request.getTargetPromptName(), 120, "目标提示词名称")
                : source.getPromptName();
        AiPromptLabel targetLabel = parseLabelOrDefault(
                request != null ? request.getTargetLabel() : null, AiPromptLabel.DRAFT
        );

        List<ExtAiPrompt> lockedTargetRows = promptMapper.lockByTenantAndCode(workTenantId, targetCode);
        if (!CollectionUtils.isEmpty(lockedTargetRows)) {
            throw new BusinessException(
                    CommonResultCode.CONFLICT,
                    "当前工作租户已存在提示词编码 [" + targetCode + "]，请指定新编码或直接迭代新增版本"
            );
        }

        ExtAiPrompt cloned = new ExtAiPrompt();
        cloned.setTenantId(workTenantId);
        cloned.setPromptCode(targetCode);
        cloned.setPromptName(targetName);
        cloned.setCategory(source.getCategory());
        cloned.setVersionNo(1);
        cloned.setLabel(targetLabel.name());
        cloned.setContent(source.getContent());
        cloned.setVariablesSchemaJson(source.getVariablesSchemaJson());
        cloned.setPlatformShared(0);
        cloned.setStatus(0);
        cloned.setRemark("克隆自提示词 " + source.getPromptCode() + " v" + source.getVersionNo());

        TenantContextHolder.runWithTenant(workTenantId, () -> promptMapper.insert(cloned));
        cacheCoordinator.evictPromptAfterCommit(String.valueOf(workTenantId), targetCode, false);
        return toVersionVO(requireVersionById(cloned.getId(), workTenantId), operator);
    }

    /**
     * 删除指定提示词版本（{@code DRAFT} 执行物理删防二次碰撞，已被启用助手引用的编码禁止删空全部版本）。
     *
     * @param id       提示词版本主键
     * @param operator 当前操作人上下文
     */
    @Transactional(rollbackFor = Exception.class)
    public void deletePrompt(Long id, AiOperatorContext operator) {
        ExtAiPrompt existing = requireManageablePrompt(id, operator);
        Long tenantId = existing.getTenantId();
        String promptCode = existing.getPromptCode();

        List<ExtAiPrompt> lockedRows = promptMapper.lockByTenantAndCode(tenantId, promptCode);
        if (lockedRows.size() <= 1) {
            long activeRefs = isPlatformSharedRow(existing)
                    ? promptMapper.countAnyActiveAssistantsByPromptCode(promptCode)
                    : promptMapper.countActiveAssistantsByPromptCode(tenantId, promptCode);
            if (activeRefs > 0L) {
                throw new BusinessException(ExtAiResultCode.AI_PROMPT_IN_USE);
            }
        }

        if (AiPromptLabel.DRAFT.name().equals(existing.getLabel())) {
            promptMapper.physicalDeleteDraftById(id, tenantId);
        } else {
            TenantContextHolder.runWithTenant(tenantId, () -> promptMapper.deleteById(id));
        }

        cacheCoordinator.evictPromptAfterCommit(
                String.valueOf(tenantId), promptCode, isPlatformSharedRow(existing)
        );
    }

    private List<ExtAiPrompt> queryVersionsByTenant(Long tenantId, String promptCode, boolean requirePlatformShared) {
        LambdaQueryWrapper<ExtAiPrompt> wrapper = Wrappers.<ExtAiPrompt>lambdaQuery()
                .eq(ExtAiPrompt::getTenantId, tenantId)
                .eq(ExtAiPrompt::getPromptCode, promptCode);
        if (requirePlatformShared) {
            wrapper.eq(ExtAiPrompt::getPlatformShared, 1);
        }
        wrapper.orderByDesc(ExtAiPrompt::getVersionNo);
        return TenantContextHolder.runWithoutTenant(() -> promptMapper.selectList(wrapper));
    }

    private ExtAiPrompt requireVersionById(Long id, Long workTenantId) {
        return requireVisiblePrompt(id, workTenantId);
    }

    private ExtAiPrompt requireVisiblePrompt(Long id, Long workTenantId) {
        if (id == null || id <= 0L) {
            throw new BusinessException(ExtAiResultCode.AI_PROMPT_NOT_FOUND);
        }
        ExtAiPrompt entity = TenantContextHolder.runWithoutTenant(() -> promptMapper.selectById(id));
        if (entity == null || (!workTenantId.equals(entity.getTenantId()) && !isPlatformSharedRow(entity))) {
            throw new BusinessException(ExtAiResultCode.AI_PROMPT_NOT_FOUND);
        }
        return entity;
    }

    private ExtAiPrompt requireManageablePrompt(Long id, AiOperatorContext operator) {
        ExtAiPrompt entity = requireVisiblePrompt(id, operator.workTenantId());
        if (isPlatformSharedRow(entity)) {
            if (!operator.isPlatformNonObserving()) {
                throw new BusinessException(ExtAiResultCode.AI_PLATFORM_PROMPT_READONLY);
            }
            return entity;
        }
        if (!operator.workTenantId().equals(entity.getTenantId())) {
            throw new BusinessException(ExtAiResultCode.AI_PROMPT_NOT_FOUND);
        }
        return entity;
    }

    private boolean canManage(ExtAiPrompt entity, AiOperatorContext operator) {
        if (isPlatformSharedRow(entity)) {
            return operator.isPlatformNonObserving();
        }
        return operator.workTenantId().equals(entity.getTenantId());
    }

    private static boolean isPlatformSharedRow(ExtAiPrompt entity) {
        return SolidConstants.PLATFORM_TENANT_ID.equals(entity.getTenantId())
                && Integer.valueOf(1).equals(entity.getPlatformShared());
    }

    private static void applySourceScopeFilter(
            LambdaQueryWrapper<ExtAiPrompt> wrapper,
            Long workTenantId,
            String rawScope
    ) {
        String scope = AiContextSupport.trimToNull(rawScope);
        String normalizedScope = scope != null ? scope.toUpperCase(Locale.ROOT) : AiContextSupport.SOURCE_SCOPE_ALL;
        switch (normalizedScope) {
            case AiContextSupport.SOURCE_SCOPE_TENANT -> wrapper.eq(ExtAiPrompt::getTenantId, workTenantId);
            case AiContextSupport.SOURCE_SCOPE_PLATFORM_SHARED -> wrapper
                    .eq(ExtAiPrompt::getTenantId, SolidConstants.PLATFORM_TENANT_ID)
                    .eq(ExtAiPrompt::getPlatformShared, 1);
            case AiContextSupport.SOURCE_SCOPE_ALL -> wrapper.and(q -> q
                    .eq(ExtAiPrompt::getTenantId, workTenantId)
                    .or(shared -> shared
                            .eq(ExtAiPrompt::getTenantId, SolidConstants.PLATFORM_TENANT_ID)
                            .eq(ExtAiPrompt::getPlatformShared, 1)));
            default -> throw new BusinessException(
                    CommonResultCode.BAD_REQUEST,
                    "不支持的来源筛选范围: " + rawScope + "，仅允许 ALL / TENANT / PLATFORM_SHARED"
            );
        }
    }

    private static ExtAiPrompt pickRepresentativeVersion(List<ExtAiPrompt> versions) {
        return versions.stream()
                .max(Comparator
                        .comparingInt(AiPromptService::labelPriority)
                        .thenComparing(v -> v.getVersionNo() != null ? v.getVersionNo() : 0))
                .orElse(versions.getFirst());
    }

    private static int labelPriority(ExtAiPrompt entity) {
        if (AiPromptLabel.PROD.name().equals(entity.getLabel())) {
            return 3;
        }
        if (AiPromptLabel.CANARY.name().equals(entity.getLabel())) {
            return 2;
        }
        return 1;
    }

    private static AiPromptLabel parseLabelOrDefault(String raw, AiPromptLabel fallback) {
        String trimmed = AiContextSupport.trimToNull(raw);
        if (trimmed == null) {
            return fallback;
        }
        String upper = trimmed.toUpperCase(Locale.ROOT);
        for (AiPromptLabel label : AiPromptLabel.values()) {
            if (label.name().equals(upper)) {
                return label;
            }
        }
        throw new BusinessException(
                CommonResultCode.BAD_REQUEST,
                "不支持的提示词版本标签: " + trimmed + "，仅允许 DRAFT / CANARY / PROD"
        );
    }

    private static String requireContent(String raw) {
        if (!StringUtils.hasText(raw)) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "提示词正文内容不能为空");
        }
        if (raw.length() > 100_000) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "提示词正文长度不能超过 100000 字符");
        }
        return raw;
    }

    private static int resolveStatus(Integer status, Boolean enabled, int fallback) {
        if (status != null) {
            return status == 1 ? 1 : 0;
        }
        if (enabled != null) {
            return Boolean.TRUE.equals(enabled) ? 0 : 1;
        }
        return fallback;
    }

    private String serializeVariablesSchema(List<AiPromptVariableSchema> schemas) {
        if (CollectionUtils.isEmpty(schemas)) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(schemas);
        } catch (Exception ex) {
            throw new BusinessException(CommonResultCode.BAD_REQUEST, "提示词变量元数据序列化失败", ex);
        }
    }

    private List<AiPromptVariableSchema> deserializeVariablesSchema(String json) {
        if (!StringUtils.hasText(json)) {
            return Collections.emptyList();
        }
        try {
            List<AiPromptVariableSchema> parsed = objectMapper.readValue(json, VAR_SCHEMA_LIST_TYPE);
            return CollectionUtils.isEmpty(parsed) ? Collections.emptyList() : parsed;
        } catch (Exception ex) {
            return Collections.emptyList();
        }
    }

    private AiPromptPageItemVO toPageItemVO(ExtAiPrompt rep, int totalVersions, AiOperatorContext operator) {
        boolean shared = isPlatformSharedRow(rep);
        String preview = rep.getContent() != null && rep.getContent().length() > 120
                ? rep.getContent().substring(0, 120) + "..."
                : rep.getContent();
        return AiPromptPageItemVO.builder()
                .id(rep.getId())
                .tenantId(rep.getTenantId())
                .promptCode(rep.getPromptCode())
                .promptName(rep.getPromptName())
                .category(rep.getCategory())
                .activeVersionNo(rep.getVersionNo())
                .activeLabel(rep.getLabel())
                .totalVersions(totalVersions)
                .contentPreview(preview)
                .variablesSchema(deserializeVariablesSchema(rep.getVariablesSchemaJson()))
                .platformShared(Integer.valueOf(1).equals(rep.getPlatformShared()))
                .shared(shared && !operator.isPlatformNonObserving())
                .canManage(canManage(rep, operator))
                .status(rep.getStatus())
                .enabled(Integer.valueOf(0).equals(rep.getStatus()))
                .updateTime(rep.getUpdateTime())
                .build();
    }

    private AiPromptVersionVO toVersionVO(ExtAiPrompt entity, AiOperatorContext operator) {
        boolean shared = isPlatformSharedRow(entity);
        return AiPromptVersionVO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .promptCode(entity.getPromptCode())
                .promptName(entity.getPromptName())
                .category(entity.getCategory())
                .versionNo(entity.getVersionNo())
                .label(entity.getLabel())
                .content(entity.getContent())
                .variablesSchema(deserializeVariablesSchema(entity.getVariablesSchemaJson()))
                .platformShared(Integer.valueOf(1).equals(entity.getPlatformShared()))
                .shared(shared && !operator.isPlatformNonObserving())
                .canManage(canManage(entity, operator))
                .status(entity.getStatus())
                .enabled(Integer.valueOf(0).equals(entity.getStatus()))
                .remark(entity.getRemark())
                .version(entity.getVersion())
                .createBy(entity.getCreateBy())
                .createTime(entity.getCreateTime())
                .updateTime(entity.getUpdateTime())
                .build();
    }

    private record PromptGroupKey(Long tenantId, String promptCode) {
    }
}
