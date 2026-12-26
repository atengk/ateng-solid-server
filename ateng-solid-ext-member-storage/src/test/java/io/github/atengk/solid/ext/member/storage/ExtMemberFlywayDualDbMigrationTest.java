package io.github.atengk.solid.ext.member.storage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code ext-member} MySQL 与 PostgreSQL 双库 Flyway 初始化脚本幂等性、菜单种子完整性与多行 NULL 手机号唯一约束测试。
 *
 * @author Ateng
 * @since 2026-12-24
 */
class ExtMemberFlywayDualDbMigrationTest {

    private static final String MINIMAL_SYS_MENU_MYSQL = """
            CREATE TABLE IF NOT EXISTS sys_menu (
                id            BIGINT       NOT NULL,
                parent_id     BIGINT       NOT NULL DEFAULT 0,
                menu_type     VARCHAR(1)   NOT NULL,
                title         VARCHAR(64)  NOT NULL,
                name          VARCHAR(64)  NULL,
                path          VARCHAR(255) NULL,
                component     VARCHAR(255) NULL,
                redirect      VARCHAR(255) NULL,
                perms         VARCHAR(128) NULL,
                icon          VARCHAR(64)  NULL,
                sort          INT          NOT NULL DEFAULT 0,
                visible       TINYINT      NOT NULL DEFAULT 0,
                status        TINYINT      NOT NULL DEFAULT 0,
                keep_alive    TINYINT      NOT NULL DEFAULT 0,
                is_external   TINYINT      NOT NULL DEFAULT 0,
                platform_only TINYINT      NOT NULL DEFAULT 0,
                create_by     VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
                create_time   DATETIME     NOT NULL,
                update_by     VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
                update_time   DATETIME     NOT NULL,
                deleted       BIGINT       NOT NULL DEFAULT 0,
                PRIMARY KEY (id)
            );
            """;

    private static final String MINIMAL_SYS_MENU_PG = """
            CREATE TABLE IF NOT EXISTS sys_menu (
                id            BIGINT       NOT NULL,
                parent_id     BIGINT       NOT NULL DEFAULT 0,
                menu_type     VARCHAR(1)   NOT NULL,
                title         VARCHAR(64)  NOT NULL,
                name          VARCHAR(64)  NULL,
                path          VARCHAR(255) NULL,
                component     VARCHAR(255) NULL,
                redirect      VARCHAR(255) NULL,
                perms         VARCHAR(128) NULL,
                icon          VARCHAR(64)  NULL,
                sort          INT          NOT NULL DEFAULT 0,
                visible       SMALLINT     NOT NULL DEFAULT 0,
                status        SMALLINT     NOT NULL DEFAULT 0,
                keep_alive    SMALLINT     NOT NULL DEFAULT 0,
                is_external   SMALLINT     NOT NULL DEFAULT 0,
                platform_only SMALLINT     NOT NULL DEFAULT 0,
                create_by     VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
                create_time   TIMESTAMP    NOT NULL,
                update_by     VARCHAR(64)  NOT NULL DEFAULT 'SYSTEM',
                update_time   TIMESTAMP    NOT NULL,
                deleted       BIGINT       NOT NULL DEFAULT 0,
                PRIMARY KEY (id)
            );
            """;

    @Test
    @DisplayName("H2 MODE=MySQL 下 V1.0.0 与 V1.0.1 脚本须幂等执行、种子完整、图标对齐且允许多条 NULL 手机号")
    void shouldMigrateIdempotentlyOnH2MysqlMode() throws Exception {
        String url = "jdbc:h2:mem:ext_member_mysql;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        verifyMigrationAndNullPhoneUniqueness(url, MINIMAL_SYS_MENU_MYSQL,
                "db/migration/ext_member/mysql/V1.0.0__ext_member_init.sql",
                "db/migration/ext_member/mysql/V1.0.1__ext_member_menu_icons.sql");
    }

    @Test
    @DisplayName("H2 MODE=PostgreSQL 下 V1.0.0 与 V1.0.1 脚本须幂等执行、种子完整、图标对齐且允许多条 NULL 手机号")
    void shouldMigrateIdempotentlyOnH2PostgresqlMode() throws Exception {
        String url = "jdbc:h2:mem:ext_member_pg;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        verifyMigrationAndNullPhoneUniqueness(url, MINIMAL_SYS_MENU_PG,
                "db/migration/ext_member/postgresql/V1.0.0__ext_member_init.sql",
                "db/migration/ext_member/postgresql/V1.0.1__ext_member_menu_icons.sql");
    }

    private static void verifyMigrationAndNullPhoneUniqueness(
            String jdbcUrl,
            String sysMenuDdl,
            String initScriptPath,
            String iconFixScriptPath
    ) throws Exception {
        String migrationSql = new ClassPathResource(initScriptPath).getContentAsString(StandardCharsets.UTF_8);
        String iconFixSql = new ClassPathResource(iconFixScriptPath).getContentAsString(StandardCharsets.UTF_8);
        try (Connection conn = DriverManager.getConnection(jdbcUrl, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute(sysMenuDdl);
            // 连续执行两次校验幂等性
            executeSqlScript(stmt, migrationSql);
            executeSqlScript(stmt, migrationSql);
            executeSqlScript(stmt, iconFixSql);
            executeSqlScript(stmt, iconFixSql);

            Set<Long> menuIds = new HashSet<>();
            try (ResultSet rs = stmt.executeQuery("SELECT id, platform_only FROM sys_menu WHERE id BETWEEN 66000 AND 66999")) {
                while (rs.next()) {
                    menuIds.add(rs.getLong("id"));
                    assertThat(rs.getInt("platform_only")).isZero();
                }
            }
            assertThat(menuIds).containsExactlyInAnyOrder(
                    66000L, 66100L, 66101L, 66102L, 66103L,
                    66200L, 66201L, 66202L, 66203L, 66204L, 66205L
            );

            Map<Long, String> menuIcons = new HashMap<>();
            try (ResultSet rs = stmt.executeQuery("SELECT id, icon FROM sys_menu WHERE id IN (66000, 66100, 66200)")) {
                while (rs.next()) {
                    menuIcons.put(rs.getLong("id"), rs.getString("icon"));
                }
            }
            assertThat(menuIcons).containsExactlyInAnyOrderEntriesOf(Map.of(
                    66000L, "Avatar",
                    66100L, "UserFilled",
                    66200L, "Cellphone"
            ));

            // 验证多条 phone IS NULL 会员并发/连续插入不撞联合唯一索引
            stmt.executeUpdate("""
                    INSERT INTO ext_member_user (id, tenant_id, member_no, phone, nickname, gender, status, register_channel, create_time, update_time, deleted)
                    VALUES (1, 2001, 'M1001', NULL, '微信用户_0001', 2, 0, 'WECHAT_MP', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)
                    """);
            stmt.executeUpdate("""
                    INSERT INTO ext_member_user (id, tenant_id, member_no, phone, nickname, gender, status, register_channel, create_time, update_time, deleted)
                    VALUES (2, 2001, 'M1002', NULL, '微信用户_0002', 2, 0, 'WECHAT_MP', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)
                    """);
            try (ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM ext_member_user WHERE tenant_id = 2001 AND phone IS NULL")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getLong(1)).isEqualTo(2L);
            }
        }
    }

    private static void executeSqlScript(Statement stmt, String sql) throws Exception {
        StringBuilder current = new StringBuilder();
        for (String line : sql.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                continue;
            }
            current.append(line).append('\n');
            if (trimmed.endsWith(";")) {
                String statement = current.toString().trim();
                statement = statement.substring(0, statement.length() - 1);
                stmt.execute(statement);
                current.setLength(0);
            }
        }
    }
}
