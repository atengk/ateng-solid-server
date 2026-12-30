package io.github.atengk.solid.ext.workspace.search;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchCategories;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchContext;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchHit;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchProvider;
import io.github.atengk.solid.common.spi.search.SolidGlobalSearchQuery;
import io.github.atengk.solid.ext.workspace.autoconfigure.ExtWorkspaceAutoConfiguration;
import io.github.atengk.solid.ext.workspace.entity.ExtWsNote;
import io.github.atengk.solid.ext.workspace.entity.ExtWsSnippet;
import io.github.atengk.solid.ext.workspace.entity.ExtWsTodo;
import io.github.atengk.solid.ext.workspace.mapper.ExtWsNoteMapper;
import io.github.atengk.solid.ext.workspace.mapper.ExtWsSnippetMapper;
import io.github.atengk.solid.ext.workspace.mapper.ExtWsTodoMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 个人效率工作空间跨扩展全局聚合检索提供者（类别 {@code WORKSPACE}，排序权重 {@code 50}）。
 * <p>
 * 强锁定调用人 {@code (ownerTenantId, userId)}，并行覆盖本人未删便签（标题匹配）、未删待办（标题匹配）
 * 与未删常用文本片段（标题或快捷触发词匹配），合并按 {@code updatedAt DESC} 截断至 {@code query.limit()}，零 Servlet 依赖。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-30
 */
@RequiredArgsConstructor
public class WorkspacePersonalGlobalSearchProvider implements SolidGlobalSearchProvider {

    private static final int PROVIDER_ORDER = 50;

    private static final Comparator<SolidGlobalSearchHit> UPDATED_AT_DESC =
            Comparator.comparing(
                    SolidGlobalSearchHit::updatedAt,
                    Comparator.nullsLast(Comparator.reverseOrder())
            );

    private final ExtWsNoteMapper noteMapper;
    private final ExtWsTodoMapper todoMapper;
    private final ExtWsSnippetMapper snippetMapper;

    @Override
    public String getCategory() {
        return SolidGlobalSearchCategories.WORKSPACE;
    }

    @Override
    public int getOrder() {
        return PROVIDER_ORDER;
    }

    @Override
    public boolean isEnabledFor(SolidGlobalSearchContext context) {
        if (context == null || context.ownerTenantId() == null || context.userId() == null) {
            return false;
        }
        return context.enabledExtensions().isEmpty()
                || context.hasExtension(ExtWorkspaceAutoConfiguration.EXTENSION_ID);
    }

    @Override
    public List<SolidGlobalSearchHit> search(SolidGlobalSearchQuery query) {
        if (query == null
                || query.ownerTenantId() == null
                || query.userId() == null
                || !StringUtils.hasText(query.keyword())) {
            return Collections.emptyList();
        }
        Long ownerTenantId = query.ownerTenantId();
        Long userId = query.userId();
        int limit = query.limit();
        String lowerLikePattern = buildEscapedLowerContainsPattern(query.keyword());

        List<SolidGlobalSearchHit> merged = TenantContextHolder.runWithTenant(ownerTenantId, () -> {
            List<ExtWsNote> notes = noteMapper.searchActiveByTitle(ownerTenantId, userId, lowerLikePattern, limit);
            List<ExtWsTodo> todos = todoMapper.searchActiveByTitle(ownerTenantId, userId, lowerLikePattern, limit);
            List<ExtWsSnippet> snippets = snippetMapper.searchActiveByTitleOrShortcut(
                    ownerTenantId, userId, lowerLikePattern, limit
            );

            List<SolidGlobalSearchHit> hits = new ArrayList<>(notes.size() + todos.size() + snippets.size());
            for (ExtWsNote note : notes) {
                hits.add(toNoteHit(note));
            }
            for (ExtWsTodo todo : todos) {
                hits.add(toTodoHit(todo));
            }
            for (ExtWsSnippet snippet : snippets) {
                hits.add(toSnippetHit(snippet));
            }
            return hits;
        });

        if (merged.isEmpty()) {
            return Collections.emptyList();
        }
        merged.sort(UPDATED_AT_DESC);
        return merged.size() <= limit ? List.copyOf(merged) : List.copyOf(merged.subList(0, limit));
    }

    /**
     * 构造全小写且使用 {@code !} 转义 {@code !} / {@code %} / {@code _} 的安全 SQL LIKE 包含匹配模式。
     *
     * @param keyword 原始检索关键词
     * @return 如 {@code %escaped%} 的安全匹配串
     */
    public static String buildEscapedLowerContainsPattern(String keyword) {
        String lower = keyword.trim().toLowerCase(Locale.ROOT);
        String escaped = lower
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
        return "%" + escaped + "%";
    }

    private static SolidGlobalSearchHit toNoteHit(ExtWsNote note) {
        String subtitle = Integer.valueOf(1).equals(note.getPinned()) ? "置顶便签" : "个人便签";
        LocalDateTime updatedAt = note.getUpdateTime() != null ? note.getUpdateTime() : note.getCreateTime();
        return new SolidGlobalSearchHit(
                SolidGlobalSearchCategories.WORKSPACE,
                "note:" + note.getId(),
                note.getTitle(),
                subtitle,
                "便签",
                "/ext/workspace?tab=notes&id=" + note.getId(),
                updatedAt
        );
    }

    private static SolidGlobalSearchHit toTodoHit(ExtWsTodo todo) {
        String statusLabel = switch (todo.getStatus() != null ? todo.getStatus() : "TODO") {
            case "DOING" -> "进行中";
            case "DONE" -> "已完成";
            default -> "待开始";
        };
        String priorityLabel = switch (todo.getPriority() != null ? todo.getPriority() : "MEDIUM") {
            case "HIGH" -> "高优先级";
            case "LOW" -> "低优先级";
            default -> "中优先级";
        };
        LocalDateTime updatedAt = todo.getUpdateTime() != null ? todo.getUpdateTime() : todo.getCreateTime();
        return new SolidGlobalSearchHit(
                SolidGlobalSearchCategories.WORKSPACE,
                "todo:" + todo.getId(),
                todo.getTitle(),
                statusLabel + " · " + priorityLabel,
                "待办",
                "/ext/workspace?tab=todos&id=" + todo.getId(),
                updatedAt
        );
    }

    private static SolidGlobalSearchHit toSnippetHit(ExtWsSnippet snippet) {
        StringBuilder subtitle = new StringBuilder();
        if (StringUtils.hasText(snippet.getShortcut())) {
            subtitle.append(snippet.getShortcut().trim());
        }
        if (StringUtils.hasText(snippet.getCategory())) {
            if (!subtitle.isEmpty()) {
                subtitle.append(" · ");
            }
            subtitle.append(snippet.getCategory().trim());
        }
        LocalDateTime updatedAt = snippet.getUpdateTime() != null ? snippet.getUpdateTime() : snippet.getCreateTime();
        return new SolidGlobalSearchHit(
                SolidGlobalSearchCategories.WORKSPACE,
                "snippet:" + snippet.getId(),
                snippet.getTitle(),
                subtitle.isEmpty() ? "常用文本片段" : subtitle.toString(),
                "片段",
                "/ext/workspace?tab=snippets&id=" + snippet.getId(),
                updatedAt
        );
    }
}
