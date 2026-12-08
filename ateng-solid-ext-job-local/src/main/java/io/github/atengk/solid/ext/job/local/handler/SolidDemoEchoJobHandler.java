package io.github.atengk.solid.ext.job.local.handler;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.job.local.model.JobContext;
import io.github.atengk.solid.ext.job.local.spi.SolidLocalJobHandler;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

import java.util.Locale;
import java.util.Map;

/**
 * 无副作用开箱内置白名单回显示例处理器（{@code solidDemoEchoHandler}）。
 * <p>
 * 仅在 {@code ateng.solid.ext.job-local.demo-handler-enabled=true} 时装配，不写数据库、不发起外部网络请求；
 * 受控读取 {@code message}（上限 200 字符）、{@code sleepMs}（裁剪至 {@code [0, 5000]} 毫秒）与
 * 仅非 {@code prod} 环境生效的 {@code simulateFailure}。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-08
 */
public class SolidDemoEchoJobHandler implements SolidLocalJobHandler {

    /**
     * 内置示例处理器唯一编码
     */
    public static final String HANDLER_CODE = "solidDemoEchoHandler";

    private static final int MAX_MESSAGE_LENGTH = 200;
    private static final long MAX_SLEEP_MS = 5000L;
    private static final String DEFAULT_PARAMS_EXAMPLE =
            "{\"message\":\"hello solid job\",\"sleepMs\":0,\"simulateFailure\":false}";

    private final Environment environment;

    public SolidDemoEchoJobHandler(Environment environment) {
        this.environment = environment;
    }

    @Override
    public String getHandlerCode() {
        return HANDLER_CODE;
    }

    @Override
    public String getDisplayName() {
        return "回显示例处理器";
    }

    @Override
    public String getDescription() {
        return "无副作用演示处理器：支持 message(<=200字符)、sleepMs(0~5000ms) 与仅非生产生效的 simulateFailure";
    }

    @Override
    public String getDefaultParamsExample() {
        return DEFAULT_PARAMS_EXAMPLE;
    }

    @Override
    public Object execute(JobContext context, Map<String, Object> effectiveParams) throws Exception {
        String safeMessage = extractBoundedMessage(effectiveParams);
        long sleepMs = extractBoundedSleepMs(effectiveParams);
        boolean simulateFailure = extractBooleanParam(effectiveParams, "simulateFailure");
        boolean prodActive = isProdProfileActive();

        String activeTenantId = TenantContextHolder.getTenantId();
        String activeUserId = UserContextHolder.get();
        if (context != null) {
            context.log("tenantId=" + activeTenantId
                    + ", userId=" + activeUserId
                    + ", paramKeys=" + effectiveParams.keySet());
            if (StringUtils.hasText(safeMessage)) {
                context.log("echoMessage=" + safeMessage);
            }
        }

        if (sleepMs > 0L) {
            Thread.sleep(sleepMs);
        }

        if (simulateFailure) {
            if (prodActive) {
                if (context != null) {
                    context.log("prod 环境已强制忽略 simulateFailure 参数");
                }
            } else {
                String failMsg = StringUtils.hasText(safeMessage) ? safeMessage : "触发模拟失败标记";
                if (context != null) {
                    context.log("simulateFailure=true，抛出模拟异常: " + failMsg);
                }
                throw new IllegalStateException("演示任务模拟执行失败: " + failMsg);
            }
        }

        return "echo=" + (StringUtils.hasText(safeMessage) ? safeMessage : "ok")
                + ", tenantId=" + activeTenantId;
    }

    private boolean isProdProfileActive() {
        if (environment == null) {
            return false;
        }
        for (String profile : environment.getActiveProfiles()) {
            if (!StringUtils.hasText(profile)) {
                continue;
            }
            String lower = profile.trim().toLowerCase(Locale.ROOT);
            if ("prod".equals(lower)
                    || "production".equals(lower)
                    || lower.startsWith("prod-")
                    || lower.startsWith("prod_")) {
                return true;
            }
        }
        return false;
    }

    private static String extractBoundedMessage(Map<String, Object> params) {
        if (params == null || !params.containsKey("message") || params.get("message") == null) {
            return "";
        }
        String raw = String.valueOf(params.get("message"));
        if (raw.length() <= MAX_MESSAGE_LENGTH) {
            return raw;
        }
        return raw.substring(0, MAX_MESSAGE_LENGTH);
    }

    private static long extractBoundedSleepMs(Map<String, Object> params) {
        if (params == null || !params.containsKey("sleepMs") || params.get("sleepMs") == null) {
            return 0L;
        }
        Object raw = params.get("sleepMs");
        long parsed;
        if (raw instanceof Number num) {
            parsed = num.longValue();
        } else {
            try {
                parsed = Long.parseLong(String.valueOf(raw).trim());
            } catch (NumberFormatException ex) {
                return 0L;
            }
        }
        if (parsed <= 0L) {
            return 0L;
        }
        return Math.min(parsed, MAX_SLEEP_MS);
    }

    private static boolean extractBooleanParam(Map<String, Object> params, String key) {
        if (params == null || !params.containsKey(key) || params.get(key) == null) {
            return false;
        }
        Object raw = params.get(key);
        if (raw instanceof Boolean boolVal) {
            return boolVal;
        }
        return Boolean.parseBoolean(String.valueOf(raw).trim());
    }
}
