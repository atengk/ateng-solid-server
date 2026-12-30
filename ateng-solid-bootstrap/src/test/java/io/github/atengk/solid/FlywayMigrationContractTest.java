package io.github.atengk.solid;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Flyway 多方言迁移目录契约测试，校验各数据库方言目录各自完整自洽且严禁混入他库专属 DDL 语法或回流 common 目录。
 *
 * @author Ateng
 * @since 2026-11-29
 */
class FlywayMigrationContractTest {

    private static final Pattern VERSION_PREFIX_PATTERN = Pattern.compile("^(V\\d+(?:\\.\\d+)*)__.+\\.sql$");

    private static final List<DialectKeywordRule> MYSQL_ONLY_KEYWORDS = List.of(
            new DialectKeywordRule("反引号标识 (`)", Pattern.compile("`")),
            new DialectKeywordRule("MySQL ENGINE= 选项", Pattern.compile("\\bENGINE\\s*=", Pattern.CASE_INSENSITIVE)),
            new DialectKeywordRule("MySQL AUTO_INCREMENT", Pattern.compile("\\bAUTO_INCREMENT\\b", Pattern.CASE_INSENSITIVE)),
            new DialectKeywordRule("MySQL TINYINT", Pattern.compile("\\bTINYINT\\b", Pattern.CASE_INSENSITIVE)),
            new DialectKeywordRule("MySQL DATETIME", Pattern.compile("\\bDATETIME\\b", Pattern.CASE_INSENSITIVE)),
            new DialectKeywordRule("COLLATE 排序规则", Pattern.compile("\\bCOLLATE\\b", Pattern.CASE_INSENSITIVE))
    );

    private static final List<DialectKeywordRule> POSTGRES_ONLY_KEYWORDS = List.of(
            new DialectKeywordRule("PostgreSQL COMMENT ON", Pattern.compile("\\bCOMMENT\\s+ON\\b", Pattern.CASE_INSENSITIVE)),
            new DialectKeywordRule("PostgreSQL SERIAL", Pattern.compile("\\bSERIAL\\b", Pattern.CASE_INSENSITIVE)),
            new DialectKeywordRule("PostgreSQL BIGSERIAL", Pattern.compile("\\bBIGSERIAL\\b", Pattern.CASE_INSENSITIVE))
    );

    @Test
    @DisplayName("mysql 与 postgresql 目录应当各自完整持有全套迁移且文件名与版本号 1:1 对称，禁留 common 目录")
    void shouldKeepDialectDirectoriesSymmetricAndSelfContained() throws IOException {
        Map<String, Resource> mysqlScripts = scanScripts("mysql");
        Map<String, Resource> postgresScripts = scanScripts("postgresql");
        Map<String, Resource> commonScripts = scanScripts("common");

        assertThat(mysqlScripts).as("mysql 方言目录不应为空").isNotEmpty();
        assertThat(postgresScripts).as("postgresql 方言目录不应为空").isNotEmpty();
        assertThat(commonScripts).as("已取消伪通用 common 目录，严禁回流或残留迁移脚本").isEmpty();

        assertThat(postgresScripts.keySet())
                .as("mysql 与 postgresql 目录迁移文件名应当 1:1 对称")
                .containsExactlyInAnyOrderElementsOf(mysqlScripts.keySet());

        Set<String> mysqlVersions = extractVersions(mysqlScripts.keySet(), "mysql");
        Set<String> postgresVersions = extractVersions(postgresScripts.keySet(), "postgresql");

        assertThat(mysqlVersions)
                .as("mysql 方言目录应当至少包含完整自洽的 V1.0.0~V1.0.2 全套迁移")
                .contains("V1.0.0", "V1.0.1", "V1.0.2");
        assertThat(postgresVersions)
                .as("mysql 与 postgresql 目录版本号应当完全一致")
                .containsExactlyInAnyOrderElementsOf(mysqlVersions);

        // 对称校验 ext_document 双库方言迁移（含 V1.0.0 初始化与 V1.0.1 打印预设/防重审计增量）
        Map<String, Resource> docMysql = scanModuleScripts("ext_document", "mysql");
        Map<String, Resource> docPostgres = scanModuleScripts("ext_document", "postgresql");
        assertThat(docMysql).as("ext_document mysql 目录不应为空").isNotEmpty();
        assertThat(docPostgres.keySet())
                .as("ext_document mysql 与 postgresql 迁移文件名应当 1:1 对称")
                .containsExactlyInAnyOrderElementsOf(docMysql.keySet());
        assertThat(extractVersions(docMysql.keySet(), "ext_document/mysql"))
                .contains("V1.0.0", "V1.0.1");

        // 对称校验 ext_notice 双库方言迁移（含 V1.0.0 初始化与 V1.0.1 增量索引/免打扰偏好增量）
        Map<String, Resource> noticeMysql = scanModuleScripts("ext_notice", "mysql");
        Map<String, Resource> noticePostgres = scanModuleScripts("ext_notice", "postgresql");
        assertThat(noticeMysql).as("ext_notice mysql 目录不应为空").isNotEmpty();
        assertThat(noticePostgres.keySet())
                .as("ext_notice mysql 与 postgresql 迁移文件名应当 1:1 对称")
                .containsExactlyInAnyOrderElementsOf(noticeMysql.keySet());
        assertThat(extractVersions(noticeMysql.keySet(), "ext_notice/mysql"))
                .contains("V1.0.0", "V1.0.1");

        // 对称校验 ext_workflow 双库方言迁移（含 V1.0.0 初始化与 V1.0.1 个人常用审批语增量）
        Map<String, Resource> wfMysql = scanModuleScripts("ext_workflow", "mysql");
        Map<String, Resource> wfPostgres = scanModuleScripts("ext_workflow", "postgresql");
        assertThat(wfMysql).as("ext_workflow mysql 目录不应为空").isNotEmpty();
        assertThat(wfPostgres.keySet())
                .as("ext_workflow mysql 与 postgresql 迁移文件名应当 1:1 对称")
                .containsExactlyInAnyOrderElementsOf(wfMysql.keySet());
        assertThat(extractVersions(wfMysql.keySet(), "ext_workflow/mysql"))
                .contains("V1.0.0", "V1.0.1");

        // 对称校验 ext_desktop 双库方言迁移（V1.0.0 双表与 68000~68204 种子）
        Map<String, Resource> desktopMysql = scanModuleScripts("ext_desktop", "mysql");
        Map<String, Resource> desktopPostgres = scanModuleScripts("ext_desktop", "postgresql");
        assertThat(desktopMysql).as("ext_desktop mysql 目录不应为空").isNotEmpty();
        assertThat(desktopPostgres.keySet())
                .as("ext_desktop mysql 与 postgresql 迁移文件名应当 1:1 对称")
                .containsExactlyInAnyOrderElementsOf(desktopMysql.keySet());
        assertThat(extractVersions(desktopMysql.keySet(), "ext_desktop/mysql"))
                .contains("V1.0.0");

        // 对称校验 ext_workspace 双库方言迁移（V1.0.0 3+1 表模型，零 sys_menu 种子）
        Map<String, Resource> workspaceMysql = scanModuleScripts("ext_workspace", "mysql");
        Map<String, Resource> workspacePostgres = scanModuleScripts("ext_workspace", "postgresql");
        assertThat(workspaceMysql).as("ext_workspace mysql 目录不应为空").isNotEmpty();
        assertThat(workspacePostgres.keySet())
                .as("ext_workspace mysql 与 postgresql 迁移文件名应当 1:1 对称")
                .containsExactlyInAnyOrderElementsOf(workspaceMysql.keySet());
        assertThat(extractVersions(workspaceMysql.keySet(), "ext_workspace/mysql"))
                .contains("V1.0.0");
    }

    @Test
    @DisplayName("各方言目录脚本严禁混入他库专属 DDL 关键字")
    void shouldKeepDialectScriptsFreeOfForeignVendorKeywords() throws IOException {
        assertForeignKeywordsAbsent("system", scanScripts("mysql"), scanScripts("postgresql"));
        assertForeignKeywordsAbsent(
                "ext_document",
                scanModuleScripts("ext_document", "mysql"),
                scanModuleScripts("ext_document", "postgresql")
        );
        assertForeignKeywordsAbsent(
                "ext_notice",
                scanModuleScripts("ext_notice", "mysql"),
                scanModuleScripts("ext_notice", "postgresql")
        );
        assertForeignKeywordsAbsent(
                "ext_workflow",
                scanModuleScripts("ext_workflow", "mysql"),
                scanModuleScripts("ext_workflow", "postgresql")
        );
        assertForeignKeywordsAbsent(
                "ext_desktop",
                scanModuleScripts("ext_desktop", "mysql"),
                scanModuleScripts("ext_desktop", "postgresql")
        );
        assertForeignKeywordsAbsent(
                "ext_workspace",
                scanModuleScripts("ext_workspace", "mysql"),
                scanModuleScripts("ext_workspace", "postgresql")
        );
    }

    private static void assertForeignKeywordsAbsent(
            String module,
            Map<String, Resource> mysqlScripts,
            Map<String, Resource> postgresScripts
    ) throws IOException {
        assertThat(postgresScripts).isNotEmpty();
        for (Map.Entry<String, Resource> entry : postgresScripts.entrySet()) {
            String strippedSql = stripLineComments(entry.getValue().getContentAsString(StandardCharsets.UTF_8));
            for (DialectKeywordRule rule : MYSQL_ONLY_KEYWORDS) {
                assertThat(rule.pattern().matcher(strippedSql).find())
                        .as("%s postgresql 脚本 %s 严禁混入 MySQL 方言语法: %s", module, entry.getKey(), rule.label())
                        .isFalse();
            }
        }

        assertThat(mysqlScripts).isNotEmpty();
        for (Map.Entry<String, Resource> entry : mysqlScripts.entrySet()) {
            String strippedSql = stripLineComments(entry.getValue().getContentAsString(StandardCharsets.UTF_8));
            for (DialectKeywordRule rule : POSTGRES_ONLY_KEYWORDS) {
                assertThat(rule.pattern().matcher(strippedSql).find())
                        .as("%s mysql 脚本 %s 严禁混入 PostgreSQL 方言语法: %s", module, entry.getKey(), rule.label())
                        .isFalse();
            }
        }
    }

    private static Map<String, Resource> scanScripts(String folder) throws IOException {
        return scanModuleScripts("system", folder);
    }

    private static Map<String, Resource> scanModuleScripts(String module, String folder) throws IOException {
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        Resource[] resources = resolver.getResources("classpath*:db/migration/" + module + "/" + folder + "/*.sql");
        Map<String, Resource> result = new LinkedHashMap<>();
        for (Resource resource : resources) {
            String filename = resource.getFilename();
            if (filename != null) {
                result.put(filename, resource);
            }
        }
        return result;
    }

    private static Set<String> extractVersions(Set<String> filenames, String folder) {
        Set<String> versions = new TreeSet<>();
        for (String filename : filenames) {
            Matcher matcher = VERSION_PREFIX_PATTERN.matcher(filename);
            assertThat(matcher.matches())
                    .as("目录 %s 下的脚本 %s 不符合 V<version>__<desc>.sql 命名契约", folder, filename)
                    .isTrue();
            String version = matcher.group(1);
            assertThat(versions.add(version))
                    .as("目录 %s 下存在重复迁移版本号: %s", folder, version)
                    .isTrue();
        }
        return versions;
    }

    private static String stripLineComments(String sql) {
        return sql.replaceAll("(?m)^\\s*--.*$", "");
    }

    private record DialectKeywordRule(String label, Pattern pattern) {
    }
}
