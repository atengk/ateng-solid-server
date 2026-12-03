package io.github.atengk.solid.common.spi.extension;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 可插拔扩展同库独立 Flyway 迁移命名、多方言路径与基线默认参数契约，
 * 供各业务扩展 Starter 在构造 {@code FlywayModuleRegistration} 时统一复用，避免多方言 SQL 标识冲突与内核版本序列碰撞。
 *
 * @author Ateng
 * @since 2026-12-03
 */
public final class ExtensionFlywayConventions {

    /**
     * 扩展模块首次在既有内核 Schema 上初始化独立历史表时使用的默认基线版本（使 {@code V1.0.0__*.sql} 正常纳入迁移执行）。
     */
    public static final String DEFAULT_BASELINE_VERSION = "0";

    /**
     * 扩展模块 Flyway 默认执行顺序，稳定排在核心系统模块迁移之后。
     */
    public static final int DEFAULT_MODULE_ORDER = 100;

    /**
     * 扩展独立 Flyway 历史表名称前缀。
     */
    public static final String HISTORY_TABLE_PREFIX = "flyway_schema_history_ext_";

    /**
     * 扩展 Flyway 模块注册名统一前缀。
     */
    public static final String MODULE_NAME_PREFIX = "ext_";

    private static final String MIGRATION_LOCATION_TEMPLATE = "classpath:db/migration/ext_%s/{vendor}";
    private static final Pattern EXTENSION_ID_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9-]*$");

    private ExtensionFlywayConventions() {
    }

    /**
     * 校验并规范化扩展标识为统一小写格式。
     *
     * @param extensionId 原始扩展标识（允许小写字母数字及连字符）
     * @return 规范化小写扩展标识
     * @throws IllegalArgumentException 扩展标识为空或不符合 {@code ^[a-z0-9][a-z0-9-]*$} 时抛出
     */
    public static String normalizeExtensionId(String extensionId) {
        if (extensionId == null) {
            throw new IllegalArgumentException("扩展标识 extensionId 不能为空");
        }
        String normalized = extensionId.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty() || !EXTENSION_ID_PATTERN.matcher(normalized).matches()) {
            throw new IllegalArgumentException("扩展标识 extensionId 格式不合法: " + extensionId);
        }
        return normalized;
    }

    /**
     * 将扩展标识转换为合法无连字符 SQL 与类路径标识段（连字符 {@code -} 转为下划线 {@code _}）。
     *
     * @param extensionId 原始扩展标识
     * @return 规范化后的安全 SQL 标识段
     * @throws IllegalArgumentException 扩展标识不合法时抛出
     */
    public static String toSqlIdentifier(String extensionId) {
        return normalizeExtensionId(extensionId).replace('-', '_');
    }

    /**
     * 生成注册给 {@code FlywayModuleRegistration} 的扩展模块名称。
     *
     * @param extensionId 原始扩展标识
     * @return 形如 {@code ext_<sqlId>} 的模块注册名
     * @throws IllegalArgumentException 扩展标识不合法时抛出
     */
    public static String moduleName(String extensionId) {
        return MODULE_NAME_PREFIX + toSqlIdentifier(extensionId);
    }

    /**
     * 生成扩展专属 Flyway 历史记录表名（该表名由底座自动纳入多租户忽略清单）。
     *
     * @param extensionId 原始扩展标识
     * @return 形如 {@code flyway_schema_history_ext_<sqlId>} 的独立历史表名
     * @throws IllegalArgumentException 扩展标识不合法时抛出
     */
    public static String historyTableName(String extensionId) {
        return HISTORY_TABLE_PREFIX + toSqlIdentifier(extensionId);
    }

    /**
     * 生成扩展独立的多方言 Flyway 迁移脚本扫描路径（支持 {@code {vendor}} 自动路由 {@code mysql} / {@code postgresql}）。
     *
     * @param extensionId 原始扩展标识
     * @return 形如 {@code classpath:db/migration/ext_<sqlId>/{vendor}} 的位置表达式
     * @throws IllegalArgumentException 扩展标识不合法时抛出
     */
    public static String migrationLocation(String extensionId) {
        return String.format(Locale.ROOT, MIGRATION_LOCATION_TEMPLATE, toSqlIdentifier(extensionId));
    }
}
