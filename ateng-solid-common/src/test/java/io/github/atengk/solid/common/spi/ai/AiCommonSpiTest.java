package io.github.atengk.solid.common.spi.ai;

import io.github.atengk.boot.core.enums.IBaseEnum;
import io.github.atengk.solid.common.autoconfigure.AiCommonAutoConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;

import java.io.ByteArrayOutputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ateng-solid-common} AI 服务口 SPI 契约、脱敏 {@code toString()} 与默认 {@code Noop} 降级装配单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class AiCommonSpiTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AiCommonAutoConfiguration.class));

    @Test
    @DisplayName("common/spi/ai 包内严禁存在实现 IBaseEnum 的枚举以防污染内核系统枚举端点")
    void shouldNotContainAnyIBaseEnumInAiSpiPackage() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(IBaseEnum.class));
        Set<BeanDefinition> candidates = scanner.findCandidateComponents("io.github.atengk.solid.common.spi.ai");
        assertThat(candidates).isEmpty();
    }

    @Test
    @DisplayName("全部 SPI 命令与结果契约均应支持 Java 序列化、空集合防御归一且 toString 严禁泄漏敏感原文")
    void shouldSerializeContractsNormalizeCollectionsAndRedactSensitiveToString() throws Exception {
        String sensitiveSysPrompt = "secret-system-prompt-token";
        String sensitiveUserMsg = "secret-user-question-123";
        String sensitiveVarVal = "secret-template-var-456";
        String sensitiveAnswer = "secret-ai-answer-789";
        String sensitiveReasoning = "secret-ai-thought-000";
        String sensitiveQuery = "secret-kb-query-xyz";

        AiChatCommand chatCmd = new AiChatCommand(
                10L,
                100L,
                "zhangsan",
                "default",
                "gpt-4o",
                "summary_tpl",
                Map.of("secretKey", sensitiveVarVal),
                sensitiveSysPrompt,
                sensitiveUserMsg,
                List.of("kb_hr"),
                0.7D,
                1024
        );
        AiCitation citation = new AiCitation(1, 201L, 301L, "员工手册.pdf", 401L, "年假天数按工龄计算", 0.92D);
        AiChatResult chatResult = new AiChatResult(
                true,
                sensitiveAnswer,
                sensitiveReasoning,
                "gpt-4o",
                120,
                80,
                200,
                List.of(citation)
        );
        AiKnowledgeSearchCommand searchCmd = new AiKnowledgeSearchCommand(
                10L,
                100L,
                List.of("kb_hr"),
                sensitiveQuery,
                5,
                0.35D,
                "bge-rerank"
        );
        AiKnowledgeHit hit = new AiKnowledgeHit(
                201L,
                "kb_hr",
                301L,
                "员工手册.pdf",
                401L,
                "切片正文",
                0.88D,
                Map.of("page", 3)
        );
        AiPromptRenderCommand renderCmd = new AiPromptRenderCommand(
                10L,
                "summary_tpl",
                "PROD",
                Map.of("secretKey", sensitiveVarVal)
        );

        assertThat(chatCmd.toString())
                .doesNotContain(sensitiveSysPrompt)
                .doesNotContain(sensitiveUserMsg)
                .doesNotContain(sensitiveVarVal);
        assertThat(chatResult.toString())
                .doesNotContain(sensitiveAnswer)
                .doesNotContain(sensitiveReasoning);
        assertThat(searchCmd.toString()).doesNotContain(sensitiveQuery);
        assertThat(renderCmd.toString()).doesNotContain(sensitiveVarVal);

        // 空集合入参应自动归一为非空不可变空集合
        AiChatCommand nullNormalizedChat = new AiChatCommand(10L, 100L, "zhangsan", null, null, null, null, null, "hi", null, null, null);
        AiKnowledgeSearchCommand nullNormalizedSearch = new AiKnowledgeSearchCommand(10L, 100L, null, "q", 5, null, null);
        AiKnowledgeHit nullNormalizedHit = new AiKnowledgeHit(1L, "k", 2L, "d", 3L, "c", 0.5D, null);
        AiPromptRenderCommand nullNormalizedRender = new AiPromptRenderCommand(10L, "p", null, null);
        assertThat(nullNormalizedChat.promptVariables()).isNotNull().isEmpty();
        assertThat(nullNormalizedChat.kbCodes()).isNotNull().isEmpty();
        assertThat(nullNormalizedSearch.kbCodes()).isNotNull().isEmpty();
        assertThat(nullNormalizedHit.metadata()).isNotNull().isEmpty();
        assertThat(nullNormalizedRender.variables()).isNotNull().isEmpty();
        assertThat(AiChatResult.unavailable().citations()).isNotNull().isEmpty();

        List<Serializable> payloads = List.of(
                chatCmd,
                citation,
                chatResult,
                searchCmd,
                hit,
                renderCmd,
                AiChatResult.unavailable()
        );
        for (Serializable payload : payloads) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ObjectOutputStream oos = new ObjectOutputStream(out)) {
                oos.writeObject(payload);
            }
            assertThat(out.toByteArray()).isNotEmpty();
        }
    }

    @Test
    @DisplayName("未注册自定义实现时默认装配 NoopSolidAiService，存在实现时自动让位")
    void shouldProvideNoopAiServiceByDefaultAndYieldToCustomImplementation() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(SolidAiService.class);
            SolidAiService service = context.getBean(SolidAiService.class);
            assertThat(service).isInstanceOf(NoopSolidAiService.class);
            assertThat(service.isEnabled()).isFalse();
            AiChatResult chatResult = service.chat(null);
            assertThat(chatResult).isNotNull();
            assertThat(chatResult.available()).isFalse();
            assertThat(chatResult.citations()).isNotNull().isEmpty();
            assertThat(service.searchKnowledge(null)).isNotNull().isEmpty();
            assertThat(service.renderPrompt(null)).isNull();
        });

        contextRunner
                .withBean("customSolidAiService", SolidAiService.class, () -> new SolidAiService() {
                    @Override
                    public boolean isEnabled() {
                        return true;
                    }

                    @Override
                    public AiChatResult chat(AiChatCommand command) {
                        return new AiChatResult(true, "ok", null, "mock", 1, 1, 2, List.of());
                    }

                    @Override
                    public List<AiKnowledgeHit> searchKnowledge(AiKnowledgeSearchCommand command) {
                        return List.of();
                    }

                    @Override
                    public String renderPrompt(AiPromptRenderCommand command) {
                        return "rendered";
                    }
                })
                .run(context -> {
                    assertThat(context).hasSingleBean(SolidAiService.class);
                    SolidAiService service = context.getBean(SolidAiService.class);
                    assertThat(service).isNotInstanceOf(NoopSolidAiService.class);
                    assertThat(service.isEnabled()).isTrue();
                    assertThat(service.chat(null).available()).isTrue();
                    assertThat(service.renderPrompt(null)).isEqualTo("rendered");
                });
    }

    @Test
    @DisplayName("SolidAiService 接口默认 isEnabled() 应返回 false")
    void shouldDefaultIsEnabledToFalse() {
        SolidAiService minimal = new SolidAiService() {
            @Override
            public AiChatResult chat(AiChatCommand command) {
                return AiChatResult.unavailable();
            }

            @Override
            public List<AiKnowledgeHit> searchKnowledge(AiKnowledgeSearchCommand command) {
                return List.of();
            }

            @Override
            public String renderPrompt(AiPromptRenderCommand command) {
                return null;
            }
        };
        assertThat(minimal.isEnabled()).isFalse();
    }
}
