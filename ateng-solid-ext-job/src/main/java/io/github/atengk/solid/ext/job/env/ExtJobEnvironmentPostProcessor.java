package io.github.atengk.solid.ext.job.env;

import io.github.atengk.job.spring.AtengJobMode;
import io.github.atengk.job.transport.http.protocol.WorkerAuthMode;
import io.github.atengk.solid.ext.job.controller.ExtJobConsoleProxyController;
import io.github.atengk.solid.ext.job.enums.ExtJobMode;
import io.github.atengk.solid.ext.job.properties.SolidExtJobProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 分布式任务调度扩展（{@code ext-job}）单开关防呆、双模式互斥与安全基线前置环境处理器。
 * <p>
 * 负责三项不可绕过的启动前环境治理：
 * 1. 当唯一主开关 {@code ateng.solid.ext.job.enabled} 未显式置为 {@code true} 时，以最高优先级覆写
 *    {@code ateng.job.enabled=false}，彻底阻断嵌入式与远程双 Starter 的默认自动装配及后台线程；
 * 2. 当扩展开启时，强制在业务进程内锁定 {@code ateng.job.http-job.enabled=false}（禁止高敏业务节点承载无代码出网 HTTP 任务），
 *    并按 {@code ateng.solid.ext.job.mode}（默认 {@code embedded}，可切换 {@code remote}）以高优先级写入
 *    {@code ateng.job.mode} 驱动上游双 Starter 互斥装配；
 * 3. 以最低优先级将 {@code ateng.solid.ext.job.*} 桥接映射为 {@code ateng.job.*} 安全默认值（允许运维按需精细调优底层参数）。
 * </p>
 *
 * @author Ateng
 * @since 2027-01-01
 */
public class ExtJobEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    /**
     * 关闭态、模式互斥与安全锁死高优先级覆盖属性源名称
     */
    public static final String OVERRIDE_PROPERTY_SOURCE_NAME = "atengSolidExtJobOverride";

    /**
     * 开启态低优先级桥接默认属性源名称
     */
    public static final String DEFAULTS_PROPERTY_SOURCE_NAME = "atengSolidExtJobDefaults";

    /**
     * 执行优先级（紧靠配置文件与环境变量解析之后）
     */
    public static final int ORDER = Ordered.LOWEST_PRECEDENCE - 20;

    static final String EXT_ENABLED_KEY = "ateng.solid.ext.job.enabled";
    static final String EXT_MODE_KEY = "ateng.solid.ext.job.mode";
    static final String JOB_ENABLED_KEY = AtengJobMode.ENABLED_PROPERTY_NAME;
    static final String JOB_MODE_KEY = AtengJobMode.PROPERTY_NAME;
    static final String HTTP_JOB_ENABLED_KEY = "ateng.job.http-job.enabled";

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
        propertySources.remove(OVERRIDE_PROPERTY_SOURCE_NAME);
        propertySources.remove(DEFAULTS_PROPERTY_SOURCE_NAME);

        // 1. 单开关零开销退让：未显式启用扩展时强压底层双 Starter 全部关闭
        boolean extEnabled = Boolean.TRUE.equals(bindBooleanOrNull(environment, EXT_ENABLED_KEY));
        if (!extEnabled) {
            Map<String, Object> disabled = new LinkedHashMap<>(2);
            disabled.put(JOB_ENABLED_KEY, Boolean.FALSE);
            propertySources.addFirst(new MapPropertySource(OVERRIDE_PROPERTY_SOURCE_NAME, disabled));
            return;
        }

        // 2. 开启态模式解析与安全硬锁：业务进程内始终关闭无代码出网 HttpJob，并以高优先级锁定 ateng.job.mode 保证双 Starter 严格互斥
        ExtJobMode mode = ExtJobMode.parse(readTrimmed(environment, EXT_MODE_KEY));
        Map<String, Object> overrides = new LinkedHashMap<>(4);
        overrides.put(HTTP_JOB_ENABLED_KEY, Boolean.FALSE);
        overrides.put(JOB_MODE_KEY, mode.configValue());
        propertySources.addFirst(new MapPropertySource(OVERRIDE_PROPERTY_SOURCE_NAME, overrides));

        // 3. 低优先级桥接宿主配置到 ateng.job.* 命名空间（不覆写运维显式配置的底层精细调优项）
        Map<String, Object> defaults = new LinkedHashMap<>(16);
        defaults.put(JOB_ENABLED_KEY, Boolean.TRUE);
        defaults.put("ateng.job.virtual-threads", Boolean.TRUE);

        String workerGroup = readTrimmed(environment, "ateng.solid.ext.job.worker-group");
        defaults.put("ateng.job.worker-group",
                StringUtils.hasText(workerGroup) ? workerGroup : SolidExtJobProperties.DEFAULT_WORKER_GROUP);

        String nodeId = readTrimmed(environment, "ateng.solid.ext.job.node-id");
        if (StringUtils.hasText(nodeId)) {
            defaults.put("ateng.job.node-id", nodeId);
        }

        Boolean workerEnabled = bindBooleanOrNull(environment, "ateng.solid.ext.job.worker-enabled");
        defaults.put("ateng.job.worker.enabled", workerEnabled != null ? workerEnabled : Boolean.TRUE);

        // 演示任务所属默认租户域自动对齐宿主多租户开关：多租户开启归属平台租户 "0"，单租户归属 "default"
        boolean hostMultiTenant = Boolean.TRUE.equals(bindBooleanOrNull(environment, "ateng.solid.tenant.enabled"));
        defaults.put("ateng.solid.ext.job.demo-tenant-id", hostMultiTenant ? "0" : "default");

        if (mode == ExtJobMode.EMBEDDED) {
            bridgeEmbeddedDefaults(environment, defaults);
        } else {
            bridgeRemoteDefaults(environment, defaults);
        }

        propertySources.addLast(new MapPropertySource(DEFAULTS_PROPERTY_SOURCE_NAME, defaults));
    }

    private static void bridgeEmbeddedDefaults(ConfigurableEnvironment environment, Map<String, Object> defaults) {
        Boolean schedulerEnabled = bindBooleanOrNull(environment, "ateng.solid.ext.job.scheduler-enabled");
        defaults.put("ateng.job.scheduler.enabled", schedulerEnabled != null ? schedulerEnabled : Boolean.TRUE);
        defaults.put("ateng.job.console.enabled", Boolean.TRUE);
        // 与 remote 代理路径保持 100% 统一，使双前端、Vite、Nginx 与 Cloud 网关路由零切换成本
        defaults.put("ateng.job.console.base-path", ExtJobConsoleProxyController.MOUNT_PREFIX);

        String tenantHeader = readTrimmed(environment, "ateng.solid.ext.job.console.tenant-header-name");
        defaults.put("ateng.job.console.tenant-header",
                StringUtils.hasText(tenantHeader) ? tenantHeader : "X-Ateng-Job-Tenant");
        defaults.put("ateng.job.console.frame-ancestors", "'self'");
        defaults.put("ateng.job.schema.auto-migrate", Boolean.TRUE);
    }

    private static void bridgeRemoteDefaults(ConfigurableEnvironment environment, Map<String, Object> defaults) {
        String joinedServerUrls = readJoinedServerUrls(environment);
        if (StringUtils.hasText(joinedServerUrls)) {
            defaults.put("ateng.job.remote.server-urls", joinedServerUrls);
        }

        String authModeRaw = readTrimmed(environment, "ateng.solid.ext.job.worker-auth-mode");
        String authMode = StringUtils.hasText(authModeRaw)
                ? authModeRaw.toUpperCase(Locale.ROOT)
                : WorkerAuthMode.HMAC_SHA256.name();
        defaults.put("ateng.job.remote.auth.mode", authMode);

        String hmacSecret = readTrimmed(environment, "ateng.solid.ext.job.worker-hmac-secret");
        if (StringUtils.hasText(hmacSecret)) {
            defaults.put("ateng.job.remote.auth.hmac.secret", hmacSecret);
        }

        String staticToken = readTrimmed(environment, "ateng.solid.ext.job.worker-static-token");
        if (StringUtils.hasText(staticToken)) {
            defaults.put("ateng.job.remote.auth.static-token", staticToken);
        }
    }

    private static String readJoinedServerUrls(ConfigurableEnvironment environment) {
        List<String> collected = new ArrayList<>();
        try {
            List<String> bound = Binder.get(environment)
                    .bind("ateng.solid.ext.job.server-urls", Bindable.listOf(String.class))
                    .orElse(null);
            if (bound != null) {
                for (String item : bound) {
                    collectSplitUrls(item, collected);
                }
            }
        } catch (Exception ignored) {
            // 退回到原始字符串属性读取
        }
        if (collected.isEmpty()) {
            collectSplitUrls(environment.getProperty("ateng.solid.ext.job.server-urls"), collected);
        }
        return collected.isEmpty() ? null : String.join(",", collected);
    }

    private static void collectSplitUrls(String raw, List<String> target) {
        if (!StringUtils.hasText(raw)) {
            return;
        }
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                target.add(trimmed);
            }
        }
    }

    private static String readTrimmed(ConfigurableEnvironment environment, String key) {
        try {
            String bound = Binder.get(environment).bind(key, String.class).orElse(null);
            if (StringUtils.hasText(bound)) {
                return bound.trim();
            }
        } catch (Exception ignored) {
            // 退回直接读取属性
        }
        String raw = environment.getProperty(key);
        return StringUtils.hasText(raw) ? raw.trim() : null;
    }

    private static Boolean bindBooleanOrNull(ConfigurableEnvironment environment, String key) {
        try {
            return Binder.get(environment).bind(key, Boolean.class).orElse(null);
        } catch (Exception ex) {
            String raw = environment.getProperty(key);
            if (!StringUtils.hasText(raw)) {
                return null;
            }
            return Boolean.parseBoolean(raw.trim());
        }
    }
}
