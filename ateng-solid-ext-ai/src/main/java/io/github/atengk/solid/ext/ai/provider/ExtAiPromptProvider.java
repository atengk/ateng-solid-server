package io.github.atengk.solid.ext.ai.provider;

import io.github.atengk.boot.ai.prompt.PromptDefinition;
import io.github.atengk.boot.ai.prompt.PromptProvider;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.ai.entity.ExtAiPrompt;
import io.github.atengk.solid.ext.ai.mapper.ExtAiPromptMapper;
import io.github.atengk.solid.ext.ai.support.AiContextSupport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.util.CollectionUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 面向 {@code ateng-boot-ai} {@code PromptRegistry} 的多租户数据库版本化提示词动态提供者。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
@RequiredArgsConstructor
public class ExtAiPromptProvider implements PromptProvider {

    private final ExtAiPromptMapper promptMapper;

    /**
     * 启动初始化时全量加载已启用提示词版本；若数据库尚未迁完表结构则安全降级为空集合。
     *
     * @return 提示词定义列表
     */
    @Override
    public List<PromptDefinition> loadAll() {
        try {
            List<ExtAiPrompt> rows = promptMapper.selectAllActiveForRegistry();
            if (CollectionUtils.isEmpty(rows)) {
                return Collections.emptyList();
            }
            List<PromptDefinition> result = new ArrayList<>(rows.size() + 8);
            for (ExtAiPrompt row : rows) {
                if (row.getTenantId() == null) {
                    continue;
                }
                result.add(toScopedDefinition(String.valueOf(row.getTenantId()), row));
                if (SolidConstants.PLATFORM_TENANT_ID.equals(row.getTenantId())
                        && Integer.valueOf(1).equals(row.getPlatformShared())) {
                    // 同时注册全球共享 scope=null 定义以配合 PromptRegistry 作用域回退检索
                    result.add(toScopedDefinition(null, row));
                }
            }
            return result;
        } catch (DataAccessException ex) {
            log.debug("初始化加载 ext_ai_prompt 尚未就绪，跳过预热并在按需访问时懒加载: {}", ex.getMessage());
            return Collections.emptyList();
        }
    }

    /**
     * 按作用域与提示词编码加载全部已启用版本（支持租户私有编码与 {@code scope == null} 的平台共享编码）。
     *
     * @param scope 作用域（租户 ID 字符串，或 {@code null} 表示全局共享）
     * @param code  提示词编码
     * @return 提示词定义列表
     */
    @Override
    public List<PromptDefinition> loadByCode(String scope, String code) {
        String safeCode = AiContextSupport.trimToNull(code);
        if (safeCode == null) {
            return Collections.emptyList();
        }
        String safeScope = AiContextSupport.trimToNull(scope);
        List<ExtAiPrompt> rows;
        if (safeScope == null) {
            rows = promptMapper.selectActivePlatformSharedByCode(safeCode);
        } else {
            Long tenantId = parseTenantScope(safeScope);
            if (tenantId == null) {
                return Collections.emptyList();
            }
            rows = promptMapper.selectActiveByTenantAndCode(tenantId, safeCode);
        }
        if (CollectionUtils.isEmpty(rows)) {
            return Collections.emptyList();
        }
        return rows.stream()
                .map(row -> toScopedDefinition(safeScope, row))
                .toList();
    }

    private static PromptDefinition toScopedDefinition(String scope, ExtAiPrompt entity) {
        return PromptDefinition.builder()
                .scope(scope)
                .code(entity.getPromptCode())
                .version("v" + (entity.getVersionNo() != null ? entity.getVersionNo() : 1))
                .label(entity.getLabel())
                .content(entity.getContent())
                .description(entity.getPromptName())
                .build();
    }

    private static Long parseTenantScope(String scope) {
        try {
            long parsed = Long.parseLong(scope);
            return parsed >= 0L ? parsed : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
