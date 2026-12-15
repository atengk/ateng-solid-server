package io.github.atengk.solid.ext.workflow.api.env;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * {@code ext-workflow} 单开关联动前置环境处理器。
 * <p>
 * 以最低优先级（{@code addLast}，允许更高优先级 YAML/环境变量显式覆写）将单开关
 * {@code ateng.solid.ext.workflow.enabled} 联动推导至底座 {@code ateng.boot.workflow.*}：
 * 关闭态强制压制底座工作流引擎与 Flyway 开关为 {@code false}；开启态强制关闭底座重复 Flyway 注册，
 * 并锁定 {@code ext_wf_} 表前缀、{@code MYBATIS_PLUS} 存储模式、{@code REJECT} 字段权限防篡改、
 * {@code FAIL_FAST} 空审批人兜底策略、禁用 SpEL 求值及安全度量基线。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class ExtWorkflowEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /**
     * 低优先级默认兜底属性源名称
     */
    public static final String DEFAULTS_PROPERTY_SOURCE_NAME = "atengSolidExtWorkflowDefaults";

    /**
     * 执行优先级（紧靠配置文件与环境变量解析之后）
     */
    public static final int ORDER = Ordered.LOWEST_PRECEDENCE - 20;

    static final String EXT_ENABLED_KEY = "ateng.solid.ext.workflow.enabled";

    static final String BOOT_ENABLED_KEY = "ateng.boot.workflow.enabled";
    static final String BOOT_FLYWAY_ENABLED_KEY = "ateng.boot.workflow.flyway.enabled";
    static final String BOOT_TABLE_PREFIX_KEY = "ateng.boot.workflow.table-prefix";
    static final String BOOT_STORAGE_MODE_KEY = "ateng.boot.workflow.storage-mode";
    static final String BOOT_FIELD_PERMISSION_MODE_KEY = "ateng.boot.workflow.field-permission-mode";
    static final String BOOT_DEFAULT_EMPTY_ASSIGNEE_POLICY_KEY =
            "ateng.boot.workflow.default-empty-assignee-policy";
    static final String BOOT_SPEL_ENABLED_KEY = "ateng.boot.workflow.condition.spel-enabled";
    static final String BOOT_MAX_AUTO_STEPS_KEY = "ateng.boot.workflow.max-auto-steps";
    static final String BOOT_MAX_CONDITION_DEPTH_KEY = "ateng.boot.workflow.max-condition-depth";
    static final String BOOT_METRICS_ENABLED_KEY = "ateng.boot.workflow.metrics.enabled";

    @Override
    public int getOrder() {
        return ORDER;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (environment == null) {
            return;
        }
        MutablePropertySources propertySources = environment.getPropertySources();
        propertySources.remove(DEFAULTS_PROPERTY_SOURCE_NAME);

        boolean extEnabled = Boolean.TRUE.equals(bindBooleanOrNull(environment, EXT_ENABLED_KEY));
        Map<String, Object> defaults = new LinkedHashMap<>();
        if (!extEnabled) {
            // 底座 AtengWorkflowAutoConfiguration 默认 matchIfMissing=true，关闭态必须显式压制为 false
            defaults.put(BOOT_ENABLED_KEY, Boolean.FALSE);
            defaults.put(BOOT_FLYWAY_ENABLED_KEY, Boolean.FALSE);
            propertySources.addLast(new MapPropertySource(DEFAULTS_PROPERTY_SOURCE_NAME, defaults));
            return;
        }

        defaults.put(BOOT_ENABLED_KEY, Boolean.TRUE);
        // 由上层单轨 ext_workflow Flyway 统一接管 8 表与菜单种子迁移，关闭底座自带 Flyway 避免双轨冲突
        defaults.put(BOOT_FLYWAY_ENABLED_KEY, Boolean.FALSE);
        defaults.put(BOOT_TABLE_PREFIX_KEY, "ext_wf_");
        defaults.put(BOOT_STORAGE_MODE_KEY, "MYBATIS_PLUS");
        defaults.put(BOOT_FIELD_PERMISSION_MODE_KEY, "REJECT");
        defaults.put(BOOT_DEFAULT_EMPTY_ASSIGNEE_POLICY_KEY, "FAIL_FAST");
        defaults.put(BOOT_SPEL_ENABLED_KEY, Boolean.FALSE);
        defaults.put(BOOT_MAX_AUTO_STEPS_KEY, 64);
        defaults.put(BOOT_MAX_CONDITION_DEPTH_KEY, 16);
        defaults.put(BOOT_METRICS_ENABLED_KEY, Boolean.TRUE);
        propertySources.addLast(new MapPropertySource(DEFAULTS_PROPERTY_SOURCE_NAME, defaults));
    }

    private static Boolean bindBooleanOrNull(ConfigurableEnvironment environment, String key) {
        try {
            return Binder.get(environment).bind(key, Boolean.class).orElse(null);
        } catch (RuntimeException ex) {
            return null;
        }
    }
}
