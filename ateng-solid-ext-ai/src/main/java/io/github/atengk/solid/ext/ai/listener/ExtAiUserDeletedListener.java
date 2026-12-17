package io.github.atengk.solid.ext.ai.listener;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.ext.ai.entity.ExtAiAssistant;
import io.github.atengk.solid.ext.ai.entity.ExtAiKb;
import io.github.atengk.solid.ext.ai.entity.ExtAiKbDoc;
import io.github.atengk.solid.ext.ai.entity.ExtAiSession;
import io.github.atengk.solid.ext.ai.enums.AiVisibilityScope;
import io.github.atengk.solid.ext.ai.mapper.ExtAiAssistantMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbDocMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiSessionMapper;
import io.github.atengk.solid.ext.ai.rag.AiKbIngestionExecutor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Objects;

/**
 * 系统用户批量逻辑删除事件监听器：
 * <p>
 * 在用户被逻辑删除时，联动软删其在目标租户下的强隐私个人对话会话（{@code ext_ai_session}）、
 * {@code PRIVATE} 非内置私有助手（{@code ext_ai_assistant}）以及 {@code PRIVATE} 私有知识库（{@code ext_ai_kb}）
 * 并提交事务提交后异步清理私有知识库切片、Milvus 向量、归档原文件与内存索引分片缓存；
 * 同时严格保留 {@code ext_ai_audit_log} 永久审计流水不被任何形式删改。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
@RequiredArgsConstructor
public class ExtAiUserDeletedListener {

    private final ExtAiSessionMapper sessionMapper;
    private final ExtAiAssistantMapper assistantMapper;
    private final ExtAiKbMapper kbMapper;
    private final ExtAiKbDocMapper kbDocMapper;
    private final AiKbIngestionExecutor ingestionExecutor;

    /**
     * 响应 {@link UserDeletedEvent} 执行离职 / 被删用户的 AI 私人资产联动清理。
     *
     * @param event 用户批量逻辑删除领域事件
     */
    @EventListener
    public void onUserDeleted(UserDeletedEvent event) {
        if (event == null || event.getTenantId() == null || CollectionUtils.isEmpty(event.getUserIds())) {
            return;
        }
        Long tenantId = event.getTenantId();
        List<Long> userIds = event.getUserIds().stream()
                .filter(id -> id != null && id > 0L)
                .distinct()
                .toList();
        if (userIds.isEmpty()) {
            return;
        }

        TenantContextHolder.runWithTenant(tenantId, () -> {
            // 1. 软删被删用户的个人对话会话（保留 ext_ai_audit_log 不动）
            cleanupPersonalSessions(tenantId, userIds);
            // 2. 软删被删用户的 PRIVATE 非内置私有助手
            cleanupPrivateAssistants(tenantId, userIds);
            // 3. 软删被删用户的 PRIVATE 私有知识库及其文档，并提交切片、向量与对象存储异步回收
            cleanupPrivateKnowledgeBases(tenantId, userIds);
        });
    }

    private void cleanupPersonalSessions(Long tenantId, List<Long> userIds) {
        List<ExtAiSession> sessions = sessionMapper.selectList(
                Wrappers.<ExtAiSession>lambdaQuery()
                        .eq(ExtAiSession::getTenantId, tenantId)
                        .in(ExtAiSession::getUserId, userIds)
                        .select(ExtAiSession::getId)
        );
        if (CollectionUtils.isEmpty(sessions)) {
            return;
        }
        for (ExtAiSession session : sessions) {
            if (session != null && session.getId() != null) {
                sessionMapper.deleteById(session.getId());
            }
        }
    }

    private void cleanupPrivateAssistants(Long tenantId, List<Long> userIds) {
        List<ExtAiAssistant> assistants = assistantMapper.selectList(
                Wrappers.<ExtAiAssistant>lambdaQuery()
                        .eq(ExtAiAssistant::getTenantId, tenantId)
                        .eq(ExtAiAssistant::getVisibilityScope, AiVisibilityScope.PRIVATE.name())
                        .eq(ExtAiAssistant::getBuiltIn, 0)
                        .in(ExtAiAssistant::getOwnerUserId, userIds)
                        .select(ExtAiAssistant::getId)
        );
        if (CollectionUtils.isEmpty(assistants)) {
            return;
        }
        for (ExtAiAssistant assistant : assistants) {
            if (assistant != null && assistant.getId() != null) {
                assistantMapper.deleteById(assistant.getId());
            }
        }
    }

    private void cleanupPrivateKnowledgeBases(Long tenantId, List<Long> userIds) {
        LambdaQueryWrapper<ExtAiKb> kbWrapper = Wrappers.<ExtAiKb>lambdaQuery()
                .eq(ExtAiKb::getTenantId, tenantId)
                .eq(ExtAiKb::getVisibilityScope, AiVisibilityScope.PRIVATE.name())
                .in(ExtAiKb::getOwnerUserId, userIds);
        List<ExtAiKb> privateKbs = kbMapper.selectList(kbWrapper);
        if (CollectionUtils.isEmpty(privateKbs)) {
            return;
        }
        for (ExtAiKb kb : privateKbs) {
            if (kb == null || kb.getId() == null) {
                continue;
            }
            List<ExtAiKbDoc> docs = kbDocMapper.selectList(
                    Wrappers.<ExtAiKbDoc>lambdaQuery()
                            .eq(ExtAiKbDoc::getTenantId, tenantId)
                            .eq(ExtAiKbDoc::getKbId, kb.getId())
            );
            List<String> objectKeys = CollectionUtils.isEmpty(docs)
                    ? List.of()
                    : docs.stream()
                    .map(ExtAiKbDoc::getObjectKey)
                    .filter(StringUtils::hasText)
                    .toList();
            if (!CollectionUtils.isEmpty(docs)) {
                for (ExtAiKbDoc doc : docs) {
                    if (doc != null && doc.getId() != null) {
                        kbDocMapper.deleteById(doc.getId());
                    }
                }
            }
            kbMapper.deleteById(kb.getId());
            if (ingestionExecutor != null) {
                int activeVer = kb.getActiveIndexVersion() != null ? kb.getActiveIndexVersion() : 1;
                int dim = kb.getEmbeddingDimension() != null ? kb.getEmbeddingDimension() : 0;
                ingestionExecutor.submitKbDeleteCleanupAfterCommit(
                        tenantId, kb.getId(), activeVer, kb.getRebuildingIndexVersion(), dim, objectKeys
                );
            }
        }
        log.info("已联动清理被删用户私有 AI 知识库与助手资产（审计流水永久保留）: tenantId={}, userCount={}",
                tenantId, userIds.stream().filter(Objects::nonNull).count());
    }
}
