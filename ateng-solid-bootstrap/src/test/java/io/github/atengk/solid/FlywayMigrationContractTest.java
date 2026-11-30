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
    }

    @Test
    @DisplayName("各方言目录脚本严禁混入他库专属 DDL 关键字")
    void shouldKeepDialectScriptsFreeOfForeignVendorKeywords() throws IOException {
        Map<String, Resource> postgresScripts = scanScripts("postgresql");
        assertThat(postgresScripts).isNotEmpty();
        for (Map.Entry<String, Resource> entry : postgresScripts.entrySet()) {
            String strippedSql = stripLineComments(entry.getValue().getContentAsString(StandardCharsets.UTF_8));
            for (DialectKeywordRule rule : MYSQL_ONLY_KEYWORDS) {
                assertThat(rule.pattern().matcher(strippedSql).find())
                        .as("postgresql 脚本 %s 严禁混入 MySQL 方言语法: %s", entry.getKey(), rule.label())
                        .isFalse();
            }
        }

        Map<String, Resource> mysqlScripts = scanScripts("mysql");
        assertThat(mysqlScripts).isNotEmpty();
        for (Map.Entry<String, Resource> entry : mysqlScripts.entrySet()) {
            String strippedSql = stripLineComments(entry.getValue().getContentAsString(StandardCharsets.UTF_8));
            for (DialectKeywordRule rule : POSTGRES_ONLY_KEYWORDS) {
                assertThat(rule.pattern().matcher(strippedSql).find())
                        .as("mysql 脚本 %s 严禁混入 PostgreSQL 方言语法: %s", entry.getKey(), rule.label())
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
