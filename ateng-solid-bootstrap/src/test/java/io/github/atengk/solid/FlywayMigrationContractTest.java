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
 * Flyway 多方言迁移目录契约测试，防止方言目录脚本分叉及公共目录误入方言专属 DDL 关键字。
 *
 * @author Ateng
 * @since 2026-11-29
 */
class FlywayMigrationContractTest {

    private static final Pattern VERSION_PREFIX_PATTERN = Pattern.compile("^(V\\d+(?:\\.\\d+)*)__.+\\.sql$");

    private static final List<DialectKeywordRule> FORBIDDEN_COMMON_KEYWORDS = List.of(
            new DialectKeywordRule("反引号标识 (`)", Pattern.compile("`")),
            new DialectKeywordRule("MySQL ENGINE= 选项", Pattern.compile("\\bENGINE\\s*=", Pattern.CASE_INSENSITIVE)),
            new DialectKeywordRule("MySQL AUTO_INCREMENT", Pattern.compile("\\bAUTO_INCREMENT\\b", Pattern.CASE_INSENSITIVE)),
            new DialectKeywordRule("MySQL TINYINT", Pattern.compile("\\bTINYINT\\b", Pattern.CASE_INSENSITIVE)),
            new DialectKeywordRule("MySQL DATETIME", Pattern.compile("\\bDATETIME\\b", Pattern.CASE_INSENSITIVE)),
            new DialectKeywordRule("COLLATE 排序规则", Pattern.compile("\\bCOLLATE\\b", Pattern.CASE_INSENSITIVE)),
            new DialectKeywordRule("PostgreSQL COMMENT ON", Pattern.compile("\\bCOMMENT\\s+ON\\b", Pattern.CASE_INSENSITIVE)),
            new DialectKeywordRule("PostgreSQL SERIAL", Pattern.compile("\\bSERIAL\\b", Pattern.CASE_INSENSITIVE)),
            new DialectKeywordRule("PostgreSQL BIGSERIAL", Pattern.compile("\\bBIGSERIAL\\b", Pattern.CASE_INSENSITIVE))
    );

    @Test
    @DisplayName("mysql 与 postgresql 目录文件名及版本号应当完全对称且与 common 目录零重叠")
    void shouldKeepDialectDirectoriesSymmetricAndDisjointFromCommon() throws IOException {
        Map<String, Resource> mysqlScripts = scanScripts("mysql");
        Map<String, Resource> postgresScripts = scanScripts("postgresql");
        Map<String, Resource> commonScripts = scanScripts("common");

        assertThat(mysqlScripts).as("mysql 方言目录不应为空").isNotEmpty();
        assertThat(postgresScripts).as("postgresql 方言目录不应为空").isNotEmpty();
        assertThat(commonScripts).as("common 公共目录不应为空").isNotEmpty();

        assertThat(postgresScripts.keySet())
                .as("mysql 与 postgresql 目录迁移文件名应当 1:1 对称")
                .containsExactlyInAnyOrderElementsOf(mysqlScripts.keySet());

        Set<String> mysqlVersions = extractVersions(mysqlScripts.keySet(), "mysql");
        Set<String> postgresVersions = extractVersions(postgresScripts.keySet(), "postgresql");
        Set<String> commonVersions = extractVersions(commonScripts.keySet(), "common");

        assertThat(postgresVersions)
                .as("mysql 与 postgresql 目录版本号应当完全一致")
                .containsExactlyInAnyOrderElementsOf(mysqlVersions);
        assertThat(commonVersions)
                .as("common 目录版本号禁止与 mysql 方言目录重叠")
                .doesNotContainAnyElementsOf(mysqlVersions);
        assertThat(commonVersions)
                .as("common 目录版本号禁止与 postgresql 方言目录重叠")
                .doesNotContainAnyElementsOf(postgresVersions);
    }

    @Test
    @DisplayName("common 目录脚本当保持 ANSI SQL 纯净且禁止出现数据库方言关键字")
    void shouldKeepCommonMigrationsFreeOfDialectKeywords() throws IOException {
        Map<String, Resource> commonScripts = scanScripts("common");
        assertThat(commonScripts).isNotEmpty();

        for (Map.Entry<String, Resource> entry : commonScripts.entrySet()) {
            String rawSql = entry.getValue().getContentAsString(StandardCharsets.UTF_8);
            String strippedSql = stripLineComments(rawSql);
            for (DialectKeywordRule rule : FORBIDDEN_COMMON_KEYWORDS) {
                assertThat(rule.pattern().matcher(strippedSql).find())
                        .as("common 脚本 %s 严禁包含方言语法: %s", entry.getKey(), rule.label())
                        .isFalse();
            }
        }
    }

    private static Map<String, Resource> scanScripts(String folder) throws IOException {
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        Resource[] resources = resolver.getResources("classpath*:db/migration/system/" + folder + "/*.sql");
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
