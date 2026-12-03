package io.github.atengk.solid.common.spi.extension;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link ExtensionFlywayConventions} 可插拔扩展同库独立 Flyway 命名与默认参数契约单元测试。
 *
 * @author Ateng
 * @since 2026-12-03
 */
class ExtensionFlywayConventionsTest {

    @Test
    @DisplayName("应当生成合法且稳定的模块名、历史表名、多方言迁移路径与基线默认值")
    void shouldResolveModuleNamingAndDefaultsAccurately() {
        assertThat(ExtensionFlywayConventions.DEFAULT_BASELINE_VERSION).isEqualTo("0");
        assertThat(ExtensionFlywayConventions.DEFAULT_MODULE_ORDER).isEqualTo(100);
        assertThat(ExtensionFlywayConventions.MODULE_NAME_PREFIX).isEqualTo("ext_");
        assertThat(ExtensionFlywayConventions.HISTORY_TABLE_PREFIX).isEqualTo("flyway_schema_history_ext_");

        assertThat(ExtensionFlywayConventions.normalizeExtensionId("  Workflow ")).isEqualTo("workflow");
        assertThat(ExtensionFlywayConventions.toSqlIdentifier("workflow")).isEqualTo("workflow");
        assertThat(ExtensionFlywayConventions.moduleName("workflow")).isEqualTo("ext_workflow");
        assertThat(ExtensionFlywayConventions.historyTableName("workflow"))
                .isEqualTo("flyway_schema_history_ext_workflow");
        assertThat(ExtensionFlywayConventions.migrationLocation("workflow"))
                .isEqualTo("classpath:db/migration/ext_workflow/{vendor}");
    }

    @Test
    @DisplayName("包含连字符的 kebab-case 扩展标识应当将连字符安全转为下划线用于 SQL 标识与路径")
    void shouldNormalizeKebabCaseExtensionIdsForSqlIdentifiers() {
        assertThat(ExtensionFlywayConventions.normalizeExtensionId(" Demo-Alpha ")).isEqualTo("demo-alpha");
        assertThat(ExtensionFlywayConventions.toSqlIdentifier(" Demo-Alpha ")).isEqualTo("demo_alpha");
        assertThat(ExtensionFlywayConventions.moduleName("demo-alpha")).isEqualTo("ext_demo_alpha");
        assertThat(ExtensionFlywayConventions.historyTableName("demo-alpha"))
                .isEqualTo("flyway_schema_history_ext_demo_alpha");
        assertThat(ExtensionFlywayConventions.migrationLocation("demo-alpha"))
                .isEqualTo("classpath:db/migration/ext_demo_alpha/{vendor}");
    }

    @Test
    @DisplayName("空值、前导连字符或含非法字符的扩展标识应当显式抛出 IllegalArgumentException")
    void shouldRejectInvalidExtensionIds() {
        for (String invalidId : new String[]{null, "", "   ", "-demo", "demo_alpha", "demo.alpha", "demo/alpha"}) {
            assertThatThrownBy(() -> ExtensionFlywayConventions.normalizeExtensionId(invalidId))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> ExtensionFlywayConventions.historyTableName(invalidId))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
