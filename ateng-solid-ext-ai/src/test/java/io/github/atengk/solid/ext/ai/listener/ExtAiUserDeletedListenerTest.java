package io.github.atengk.solid.ext.ai.listener;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.solid.common.event.UserDeletedEvent;
import io.github.atengk.solid.ext.ai.entity.ExtAiAssistant;
import io.github.atengk.solid.ext.ai.entity.ExtAiKb;
import io.github.atengk.solid.ext.ai.entity.ExtAiKbDoc;
import io.github.atengk.solid.ext.ai.entity.ExtAiSession;
import io.github.atengk.solid.ext.ai.mapper.ExtAiAssistantMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbDocMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiKbMapper;
import io.github.atengk.solid.ext.ai.mapper.ExtAiSessionMapper;
import io.github.atengk.solid.ext.ai.rag.AiKbIngestionExecutor;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link ExtAiUserDeletedListener} 用户批量删除联动清理个人会话、PRIVATE 助手与 PRIVATE 知识库
 * （并保留永久审计流水）单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class ExtAiUserDeletedListenerTest {

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        for (Class<?> entityClass : List.of(
                ExtAiSession.class, ExtAiAssistant.class, ExtAiKb.class, ExtAiKbDoc.class)) {
            if (TableInfoHelper.getTableInfo(entityClass) == null) {
                TableInfoHelper.initTableInfo(assistant, entityClass);
            }
        }
    }

    @Test
    @DisplayName("响应 UserDeletedEvent 应软删本人会话/非内置私有助手/私有知识库并触发资产清理")
    void shouldCleanupPersonalAssetsOnUserDeletedEvent() {
        ExtAiSessionMapper sessionMapper = mock(ExtAiSessionMapper.class);
        ExtAiAssistantMapper assistantMapper = mock(ExtAiAssistantMapper.class);
        ExtAiKbMapper kbMapper = mock(ExtAiKbMapper.class);
        ExtAiKbDocMapper docMapper = mock(ExtAiKbDocMapper.class);
        AiKbIngestionExecutor ingestionExecutor = mock(AiKbIngestionExecutor.class);

        ExtAiSession s1 = new ExtAiSession();
        s1.setId(301L);
        when(sessionMapper.selectList(any())).thenReturn(List.of(s1));

        ExtAiAssistant a1 = new ExtAiAssistant();
        a1.setId(401L);
        when(assistantMapper.selectList(any())).thenReturn(List.of(a1));

        ExtAiKb privateKb = new ExtAiKb();
        privateKb.setId(501L);
        privateKb.setTenantId(100L);
        privateKb.setActiveIndexVersion(2);
        privateKb.setEmbeddingDimension(4);
        when(kbMapper.selectList(any())).thenReturn(List.of(privateKb));

        ExtAiKbDoc doc = new ExtAiKbDoc();
        doc.setId(601L);
        doc.setObjectKey("ext-ai/kb/100/501/manual.md");
        when(docMapper.selectList(any())).thenReturn(List.of(doc));

        ExtAiUserDeletedListener listener = new ExtAiUserDeletedListener(
                sessionMapper, assistantMapper, kbMapper, docMapper, ingestionExecutor
        );

        listener.onUserDeleted(UserDeletedEvent.builder()
                .tenantId(100L)
                .userIds(List.of(1001L))
                .build());

        verify(sessionMapper, times(1)).deleteById(301L);
        verify(assistantMapper, times(1)).deleteById(401L);
        verify(docMapper, times(1)).deleteById(601L);
        verify(kbMapper, times(1)).deleteById(501L);
        verify(ingestionExecutor, times(1)).submitKbDeleteCleanupAfterCommit(
                eq(100L), eq(501L), eq(2), eq(null), eq(4), eq(List.of("ext-ai/kb/100/501/manual.md"))
        );
    }
}
