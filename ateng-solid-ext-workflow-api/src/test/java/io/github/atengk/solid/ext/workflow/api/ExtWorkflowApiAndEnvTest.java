package io.github.atengk.solid.ext.workflow.api;

import io.github.atengk.boot.core.annotation.EnumAlias;
import io.github.atengk.boot.core.code.ResultCodeUtil;
import io.github.atengk.solid.ext.workflow.api.command.WorkflowRemoteStartCommand;
import io.github.atengk.solid.ext.workflow.api.dto.WorkflowRemoteHistoryDTO;
import io.github.atengk.solid.ext.workflow.api.dto.WorkflowRemoteInstanceDTO;
import io.github.atengk.solid.ext.workflow.api.enums.WorkflowAttachmentUploadMode;
import io.github.atengk.solid.ext.workflow.api.enums.WorkflowCategoryEnum;
import io.github.atengk.solid.ext.workflow.api.env.ExtWorkflowEnvironmentPostProcessor;
import io.github.atengk.solid.ext.workflow.api.event.WorkflowStatusChangedEvent;
import io.github.atengk.solid.ext.workflow.api.properties.SolidExtWorkflowProperties;
import io.github.atengk.solid.ext.workflow.api.result.ExtWorkflowResultCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.io.Serializable;
import java.util.Arrays;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * {@code ext-workflow-api} 错误码分段、静态分类枚举、序列化契约及单开关联动环境处理器单元测试。
 *
 * @author Ateng
 * @since 2026-12-15
 */
class ExtWorkflowApiAndEnvTest {

    @Test
    @DisplayName("ExtWorkflowResultCode 应当精确覆盖 120001~120025 且全局唯一")
    void shouldValidateResultCodeSegmentAndUniqueness() {
        ExtWorkflowResultCode[] values = ExtWorkflowResultCode.values();
        assertThat(values).hasSize(25);
        for (int i = 0; i < values.length; i++) {
            assertThat(values[i].getCode()).isEqualTo(120001 + i);
            assertThat(values[i].getMsg()).isNotBlank();
            assertThat(values[i].getHttpStatus()).isBetween(400, 503);
        }
        assertThatCode(() -> ResultCodeUtil.assertUnique(Arrays.asList(values))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("WorkflowCategoryEnum 与全量 DTO / Command / Event 契约应当满足注解与序列化约束")
    void shouldValidateCategoryEnumAndSerializableContracts() {
        EnumAlias alias = WorkflowCategoryEnum.class.getAnnotation(EnumAlias.class);
        assertThat(alias).isNotNull();
        assertThat(alias.value()).isEqualTo("workflowCategory");
        assertThat(WorkflowCategoryEnum.values()).hasSize(6);
        assertThat(WorkflowCategoryEnum.fromCode("finance")).isEqualTo(WorkflowCategoryEnum.FINANCE);
        assertThat(WorkflowCategoryEnum.fromCode("unknown")).isNull();

        assertThat(Serializable.class).isAssignableFrom(WorkflowRemoteStartCommand.class);
        assertThat(Serializable.class).isAssignableFrom(WorkflowRemoteInstanceDTO.class);
        assertThat(Serializable.class).isAssignableFrom(WorkflowRemoteHistoryDTO.class);
        assertThat(Serializable.class).isAssignableFrom(WorkflowStatusChangedEvent.class);

        SolidExtWorkflowProperties defaults = new SolidExtWorkflowProperties();
        assertThat(defaults.isEnabled()).isFalse();
        assertThat(defaults.getMaxNodesPerGraph()).isEqualTo(100);
        assertThat(defaults.getMaxDefinitionJsonBytes()).isEqualTo(524_288);
        assertThat(defaults.getMaxReportLineDepth()).isEqualTo(5);
        assertThat(defaults.getAttachment().getUploadMode()).isEqualTo(WorkflowAttachmentUploadMode.AUTO);
        assertThat(defaults.getAttachment().getAllowedExtensions())
                .containsExactly("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "png", "jpg", "jpeg", "webp", "zip");
    }

    @Test
    @DisplayName("ExtWorkflowEnvironmentPostProcessor 在关闭态与开启态均应精确推导底座配置并支持高优先级覆盖")
    void shouldDeriveWorkflowDefaultsOnToggleOffAndOn() {
        ExtWorkflowEnvironmentPostProcessor processor = new ExtWorkflowEnvironmentPostProcessor();

        MockEnvironment disabledEnv = new MockEnvironment();
        processor.postProcessEnvironment(disabledEnv, null);
        assertThat(disabledEnv.getProperty("ateng.boot.workflow.enabled", Boolean.class)).isFalse();
        assertThat(disabledEnv.getProperty("ateng.boot.workflow.flyway.enabled", Boolean.class)).isFalse();

        MockEnvironment enabledEnv = new MockEnvironment();
        enabledEnv.setProperty("ateng.solid.ext.workflow.enabled", "true");
        enabledEnv.getPropertySources().addFirst(new MapPropertySource("highPriority", Map.of(
                "ateng.boot.workflow.condition.spel-enabled", "true"
        )));
        processor.postProcessEnvironment(enabledEnv, null);

        assertThat(enabledEnv.getProperty("ateng.boot.workflow.enabled", Boolean.class)).isTrue();
        assertThat(enabledEnv.getProperty("ateng.boot.workflow.flyway.enabled", Boolean.class)).isFalse();
        assertThat(enabledEnv.getProperty("ateng.boot.workflow.table-prefix")).isEqualTo("ext_wf_");
        assertThat(enabledEnv.getProperty("ateng.boot.workflow.storage-mode")).isEqualTo("MYBATIS_PLUS");
        assertThat(enabledEnv.getProperty("ateng.boot.workflow.field-permission-mode")).isEqualTo("REJECT");
        assertThat(enabledEnv.getProperty("ateng.boot.workflow.default-empty-assignee-policy")).isEqualTo("FAIL_FAST");
        assertThat(enabledEnv.getProperty("ateng.boot.workflow.max-auto-steps", Integer.class)).isEqualTo(64);
        assertThat(enabledEnv.getProperty("ateng.boot.workflow.max-condition-depth", Integer.class)).isEqualTo(16);
        assertThat(enabledEnv.getProperty("ateng.boot.workflow.metrics.enabled", Boolean.class)).isTrue();
        // 高优先级显式配置应保留生效（addLast 兜底不被强制覆盖）
        assertThat(enabledEnv.getProperty("ateng.boot.workflow.condition.spel-enabled", Boolean.class)).isTrue();
    }
}
