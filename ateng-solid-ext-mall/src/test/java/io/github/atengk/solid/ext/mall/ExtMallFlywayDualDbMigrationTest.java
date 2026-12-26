package io.github.atengk.solid.ext.mall;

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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code ext-mall} MySQL 与 PostgreSQL 双库 Flyway 初始化脚本幂等性、表结构（无冗余 {@code locked_stock}）、
 * 唯一索引与 {@code 67000 ~ 67504} 菜单权限种子完整性测试。
 *
 * @author Ateng
 * @since 2026-12-25
 */
class ExtMallFlywayDualDbMigrationTest {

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

    private static final Set<String> EXPECTED_TABLES = Set.of(
            "ext_mall_banner",
            "ext_mall_category",
            "ext_mall_spu",
            "ext_mall_sku",
            "ext_mall_cart_item",
            "ext_mall_address",
            "ext_mall_order",
            "ext_mall_order_item",
            "ext_mall_after_sale"
    );

    private static final Set<Long> EXPECTED_MENU_IDS = Set.of(
            67000L,
            67100L, 67101L, 67102L, 67103L,
            67200L, 67201L, 67202L, 67203L,
            67300L, 67301L, 67302L, 67303L, 67304L, 67305L,
            67400L, 67401L, 67402L, 67403L,
            67500L, 67501L, 67502L, 67503L, 67504L
    );

    @Test
    @DisplayName("H2 MODE=MySQL 下 V1.0.0 与 V1.0.1 脚本须幂等执行、9 表齐全且无 locked_stock、24 条种子完整且图标对齐")
    void shouldMigrateIdempotentlyOnH2MysqlMode() throws Exception {
        String url = "jdbc:h2:mem:ext_mall_mysql;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        verifyMigration(url, MINIMAL_SYS_MENU_MYSQL,
                "db/migration/ext_mall/mysql/V1.0.0__ext_mall_init.sql",
                "db/migration/ext_mall/mysql/V1.0.1__ext_mall_menu_icons.sql");
    }

    @Test
    @DisplayName("H2 MODE=PostgreSQL 下 V1.0.0 与 V1.0.1 脚本须幂等执行、9 表齐全且无 locked_stock、24 条种子完整且图标对齐")
    void shouldMigrateIdempotentlyOnH2PostgresqlMode() throws Exception {
        String url = "jdbc:h2:mem:ext_mall_pg;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
        verifyMigration(url, MINIMAL_SYS_MENU_PG,
                "db/migration/ext_mall/postgresql/V1.0.0__ext_mall_init.sql",
                "db/migration/ext_mall/postgresql/V1.0.1__ext_mall_menu_icons.sql");
    }

    private static void verifyMigration(String jdbcUrl, String sysMenuDdl, String initScriptPath, String iconFixScriptPath) throws Exception {
        String migrationSql = new ClassPathResource(initScriptPath).getContentAsString(StandardCharsets.UTF_8);
        String iconFixSql = new ClassPathResource(iconFixScriptPath).getContentAsString(StandardCharsets.UTF_8);
        try (Connection conn = DriverManager.getConnection(jdbcUrl, "sa", "");
             Statement stmt = conn.createStatement()) {
            stmt.execute(sysMenuDdl);
            // 连续执行两次验证幂等性
            executeSqlScript(stmt, migrationSql);
            executeSqlScript(stmt, migrationSql);
            executeSqlScript(stmt, iconFixSql);
            executeSqlScript(stmt, iconFixSql);

            Set<String> tables = new HashSet<>();
            try (ResultSet rs = conn.getMetaData().getTables(null, null, "%", new String[]{"TABLE"})) {
                while (rs.next()) {
                    tables.add(rs.getString("TABLE_NAME").toLowerCase());
                }
            }
            assertThat(tables).containsAll(EXPECTED_TABLES);

            Set<String> skuColumns = new HashSet<>();
            try (ResultSet rs = conn.getMetaData().getColumns(null, null, "ext_mall_sku", null)) {
                while (rs.next()) {
                    skuColumns.add(rs.getString("COLUMN_NAME").toLowerCase());
                }
            }
            assertThat(skuColumns).contains("stock", "sold_count").doesNotContain("locked_stock");

            Set<Long> menuIds = new HashSet<>();
            try (ResultSet rs = stmt.executeQuery("SELECT id, platform_only FROM sys_menu WHERE id BETWEEN 67000 AND 67999")) {
                while (rs.next()) {
                    menuIds.add(rs.getLong("id"));
                    assertThat(rs.getInt("platform_only")).isZero();
                }
            }
            assertThat(menuIds).containsExactlyInAnyOrderElementsOf(EXPECTED_MENU_IDS);

            Map<Long, String> menuIcons = new HashMap<>();
            try (ResultSet rs = stmt.executeQuery("SELECT id, icon FROM sys_menu WHERE id IN (67000, 67100, 67200, 67300, 67400, 67500)")) {
                while (rs.next()) {
                    menuIcons.put(rs.getLong("id"), rs.getString("icon"));
                }
            }
            assertThat(menuIcons).containsExactlyInAnyOrderEntriesOf(Map.of(
                    67000L, "ShoppingBag",
                    67100L, "Picture",
                    67200L, "Grid",
                    67300L, "Goods",
                    67400L, "Tickets",
                    67500L, "RefreshLeft"
            ));

            // 验证购物车 (tenant_id, member_id, sku_id) 联合唯一索引生效
            stmt.executeUpdate("""
                    INSERT INTO ext_mall_cart_item (id, tenant_id, member_id, spu_id, sku_id, qty, selected, create_time, update_time)
                    VALUES (1, 100, 200, 300, 400, 1, 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                    """);
            assertThatThrownBy(() -> stmt.executeUpdate("""
                    INSERT INTO ext_mall_cart_item (id, tenant_id, member_id, spu_id, sku_id, qty, selected, create_time, update_time)
                    VALUES (2, 100, 200, 300, 400, 2, 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                    """)).isInstanceOf(Exception.class);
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
