package io.github.atengk.solid.ext.job.properties;

import io.github.atengk.job.transport.http.protocol.WorkerAuthMode;
import io.github.atengk.solid.ext.job.enums.ExtJobMode;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 分布式任务调度扩展（{@code ext-job}）强类型配置属性（前缀 {@code ateng.solid.ext.job}）。
 * <p>
 * 统一收口外置 {@code ateng-job-server} 地址、零库远程执行器工作组与机器鉴权参数、
 * 受权控制台同源 BFF 代理边界以及生产环境安全护栏配置；所有 {@link #toString()} 方法均严格脱敏，
 * 严禁将机器密钥或代理共享密钥回显至日志。
 * </p>
 *
 * @author Ateng
 * @since 2027-01-01
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "ateng.solid.ext.job")
public class SolidExtJobProperties {

    /**
     * 宿主远程执行器默认独立工作组（与共用调度中心内的 demo 或其他业务系统逻辑隔离）
     */
    public static final String DEFAULT_WORKER_GROUP = "solid-server";

    /**
     * 宿主端受权控制台代理统一前缀（对应 upstream 的 {@code X-Forwarded-Prefix}）
     */
    public static final String CONSOLE_PROXY_PREFIX = "/admin/ext/job/console";

    /**
     * 默认外置控制台上游根路径
     */
    public static final String DEFAULT_UPSTREAM_BASE_PATH = "/ateng-job";

    /**
     * 扩展唯一主开关（默认关闭，遵循 ADR-0005 零开销退让与单开关裁决原则）
     */
    private boolean enabled = false;

    /**
     * 调度中心运行模式（{@code embedded} 内嵌默认 / {@code remote} 外接独立 {@code ateng-job-server}）
     */
    private ExtJobMode mode = ExtJobMode.EMBEDDED;

    /**
     * 内嵌模式下是否启用本地调度器角色（仅 {@code mode=embedded} 生效，默认 {@code true}）
     */
    private boolean schedulerEnabled = true;

    /**
     * 外置 {@code ateng-job-server} 服务地址列表（仅 {@code mode=remote} 使用，支持 YAML 列表或单个逗号分隔地址串）
     */
    private List<String> serverUrls = new ArrayList<>();

    /**
     * 当前远程执行器可选节点标识（留空由 {@code ateng-job} 自动生成）
     */
    private String nodeId = "";

    /**
     * 宿主远程执行器注册工作组名称（默认 {@code solid-server}）
     */
    private String workerGroup = DEFAULT_WORKER_GROUP;

    /**
     * 是否在本业务进程内启动远程 Pull 执行器（置为 {@code false} 时降级为纯远程客户端 + BFF 代理模式）
     */
    private boolean workerEnabled = true;

    /**
     * 远程执行器对接外置中心的机器鉴权模式（默认 {@link WorkerAuthMode#HMAC_SHA256}）
     */
    private WorkerAuthMode workerAuthMode = WorkerAuthMode.HMAC_SHA256;

    /**
     * {@code HMAC_SHA256} 机器签名密钥（严禁硬编码真实凭据，由环境变量或本地忽略配置注入）
     */
    private String workerHmacSecret = "";

    /**
     * {@code STATIC_TOKEN} 静态机器令牌（仅当 {@code workerAuthMode=STATIC_TOKEN} 时生效）
     */
    private String workerStaticToken = "";

    /**
     * 是否注册零副作用内置演示任务处理器（常规 DTO {@code @AtengJob} 与轻量动态切片示例，默认关闭且生产环境禁止开启）
     */
    private boolean demoHandlersEnabled = false;

    /**
     * 受权控制台同源 BFF 反向代理与多租户透传配置
     */
    private ConsoleProperties console = new ConsoleProperties();

    /**
     * 归一化并拆分全部有效外置调度中心地址（自动剔除空白项并去除尾部斜杠）。
     *
     * @return 非空地址列表（可能为空列表）
     */
    public List<String> resolveServerUrls() {
        List<String> normalized = new ArrayList<>();
        if (serverUrls == null) {
            return normalized;
        }
        for (String entry : serverUrls) {
            if (!StringUtils.hasText(entry)) {
                continue;
            }
            for (String segment : entry.split(",")) {
                String trimmed = segment.trim();
                while (trimmed.endsWith("/")) {
                    trimmed = trimmed.substring(0, trimmed.length() - 1);
                }
                if (!trimmed.isEmpty()) {
                    normalized.add(trimmed);
                }
            }
        }
        return normalized;
    }

    /**
     * 解析当前生效的运行模式（缺省回落 {@link ExtJobMode#EMBEDDED}）。
     *
     * @return 运行模式
     */
    public ExtJobMode resolveEffectiveMode() {
        return mode != null ? mode : ExtJobMode.EMBEDDED;
    }

    /**
     * 当前是否处于内嵌模式。
     *
     * @return {@code true} 表示内嵌模式
     */
    public boolean isEmbeddedMode() {
        return resolveEffectiveMode() == ExtJobMode.EMBEDDED;
    }

    /**
     * 当前是否处于外接独立服务端模式。
     *
     * @return {@code true} 表示远程外接模式
     */
    public boolean isRemoteMode() {
        return resolveEffectiveMode() == ExtJobMode.REMOTE;
    }

    /**
     * 解析当前生效的工作组名称（空白时回落 {@link #DEFAULT_WORKER_GROUP}）。
     *
     * @return 规范化工作组名称
     */
    public String resolveEffectiveWorkerGroup() {
        return StringUtils.hasText(workerGroup) ? workerGroup.trim() : DEFAULT_WORKER_GROUP;
    }

    /**
     * 解析控制台代理转发的上游调度中心基址（优先 {@code console.upstreamUrl}，否则取 {@code serverUrls} 首项）。
     *
     * @return 去除尾部斜杠的上游基址；未配置时返回 {@code null}
     */
    public String resolveConsoleUpstreamUrl() {
        if (console != null && StringUtils.hasText(console.getUpstreamUrl())) {
            String trimmed = console.getUpstreamUrl().trim();
            while (trimmed.endsWith("/")) {
                trimmed = trimmed.substring(0, trimmed.length() - 1);
            }
            return trimmed.isEmpty() ? null : trimmed;
        }
        List<String> urls = resolveServerUrls();
        return urls.isEmpty() ? null : urls.getFirst();
    }

    @Override
    public String toString() {
        return "SolidExtJobProperties[enabled=" + enabled
                + ", mode=" + resolveEffectiveMode().configValue()
                + ", schedulerEnabled=" + schedulerEnabled
                + ", serverUrlsCount=" + resolveServerUrls().size()
                + ", workerGroup=" + resolveEffectiveWorkerGroup()
                + ", workerEnabled=" + workerEnabled
                + ", workerAuthMode=" + workerAuthMode
                + ", hasWorkerHmacSecret=" + StringUtils.hasText(workerHmacSecret)
                + ", hasWorkerStaticToken=" + StringUtils.hasText(workerStaticToken)
                + ", demoHandlersEnabled=" + demoHandlersEnabled
                + ", console=" + console + "]";
    }

    /**
     * 受权控制台同源反向代理与二维数据域隔离配置（{@code ateng.solid.ext.job.console.*}）。
     */
    @Getter
    @Setter
    public static class ConsoleProperties {

        /**
         * 可选控制台上游独立地址覆盖（留空默认复用 {@code server-urls} 首项）
         */
        private String upstreamUrl = "";

        /**
         * 外置 {@code ateng-job-server} 控制台挂载基路径（默认 {@code /ateng-job}）
         */
        private String upstreamBasePath = DEFAULT_UPSTREAM_BASE_PATH;

        /**
         * 上游 {@code TRUSTED_HEADER} 模式代理共享密钥请求头名（默认 {@code X-Ateng-Job-Proxy-Secret}）
         */
        private String proxySharedSecretHeader = "X-Ateng-Job-Proxy-Secret";

        /**
         * 上游 {@code TRUSTED_HEADER} 模式代理共享密钥（生产环境强制非空且长度不少于 16 位）
         */
        private String proxySharedSecret = "";

        /**
         * 前端嵌入控制台发往宿主 BFF 的独立调度租户头名（避开宿主网关强校验数字类型的 {@code X-Tenant-Id}）
         */
        private String tenantHeaderName = "X-Ateng-Job-Tenant";

        /**
         * 前端嵌入控制台发往宿主网关的认证令牌头名（对齐宿主管理端 {@code satoken-admin}）
         */
        private String authHeaderName = "satoken-admin";

        /**
         * 前端认证令牌值前缀（管理端 {@code satoken-admin} 为裸令牌，默认空串）
         */
        private String authHeaderPrefix = "";

        /**
         * BFF 访问外置调度中心的 TCP 连接超时（默认 5 秒）
         */
        private Duration connectTimeout = Duration.ofSeconds(5);

        /**
         * BFF 转发普通控制面 REST 与静态资源的请求超时（默认 30 秒）
         */
        private Duration requestTimeout = Duration.ofSeconds(30);

        /**
         * BFF 转发实时 SSE 日志流的读取超时（默认 30 分钟，对齐网关与 Nginx 长连窗口）
         */
        private Duration sseReadTimeout = Duration.ofMinutes(30);

        /**
         * 普通业务租户允许观测与操作的工作组白名单（留空默认收敛至宿主自身 {@code workerGroup}）
         */
        private List<String> tenantAllowedWorkerGroups = new ArrayList<>();

        /**
         * 平台超级管理员允许观测与操作的工作组白名单（留空表示不限制，可全局观测全部工作组）
         */
        private List<String> platformAllowedWorkerGroups = new ArrayList<>();

        /**
         * 归一化上游控制台基路径（确保以 {@code /} 开头且无多余尾部斜杠）。
         *
         * @return 规范化基路径，默认 {@code /ateng-job}
         */
        public String resolveNormalizedUpstreamBasePath() {
            if (!StringUtils.hasText(upstreamBasePath)) {
                return DEFAULT_UPSTREAM_BASE_PATH;
            }
            String trimmed = upstreamBasePath.trim();
            while (trimmed.endsWith("/") && trimmed.length() > 1) {
                trimmed = trimmed.substring(0, trimmed.length() - 1);
            }
            if (!trimmed.startsWith("/")) {
                trimmed = "/" + trimmed;
            }
            return trimmed;
        }

        /**
         * 解析代理共享密钥请求头名称（空白回落 {@code X-Ateng-Job-Proxy-Secret}）。
         *
         * @return 规范化请求头名
         */
        public String resolveProxySharedSecretHeader() {
            return StringUtils.hasText(proxySharedSecretHeader)
                    ? proxySharedSecretHeader.trim()
                    : "X-Ateng-Job-Proxy-Secret";
        }

        /**
         * 解析独立调度租户头名称（空白回落 {@code X-Ateng-Job-Tenant}）。
         *
         * @return 规范化请求头名
         */
        public String resolveTenantHeaderName() {
            return StringUtils.hasText(tenantHeaderName) ? tenantHeaderName.trim() : "X-Ateng-Job-Tenant";
        }

        /**
         * 解析管理端认证头名称（空白回落 {@code satoken-admin}）。
         *
         * @return 规范化请求头名
         */
        public String resolveAuthHeaderName() {
            return StringUtils.hasText(authHeaderName) ? authHeaderName.trim() : "satoken-admin";
        }

        @Override
        public String toString() {
            return "ConsoleProperties[hasUpstreamUrl=" + StringUtils.hasText(upstreamUrl)
                    + ", upstreamBasePath=" + resolveNormalizedUpstreamBasePath()
                    + ", proxySharedSecretHeader=" + resolveProxySharedSecretHeader()
                    + ", hasProxySharedSecret=" + StringUtils.hasText(proxySharedSecret)
                    + ", tenantHeaderName=" + resolveTenantHeaderName()
                    + ", authHeaderName=" + resolveAuthHeaderName()
                    + ", connectTimeout=" + connectTimeout
                    + ", requestTimeout=" + requestTimeout
                    + ", sseReadTimeout=" + sseReadTimeout
                    + ", tenantAllowedWorkerGroups=" + tenantAllowedWorkerGroups
                    + ", platformAllowedWorkerGroups=" + platformAllowedWorkerGroups + "]";
        }
    }
}
