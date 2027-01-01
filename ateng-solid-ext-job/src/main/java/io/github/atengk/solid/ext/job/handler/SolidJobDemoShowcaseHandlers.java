package io.github.atengk.solid.ext.job.handler;

import io.github.atengk.job.core.handler.JobContext;
import io.github.atengk.job.core.model.JobResult;
import io.github.atengk.job.core.model.OverlappingPolicy;
import io.github.atengk.job.spring.annotation.AtengJob;
import org.springframework.util.StringUtils;

/**
 * 分布式任务调度扩展内置零副作用场景化示范处理器集合（受 {@code ateng.solid.ext.job.demo-handlers-enabled=true} 控制，生产环境禁止开启）。
 * <p>
 * 面向开发联调与控制台直观展示，声明三类可直接自动注册到 {@code ateng-job} 任务定义列表的代表性任务：
 * 1. {@link #HEALTH_CHECK_HANDLER}：定时 CRON 节点运行态与 JVM 指标巡检（默认开启，持续驱动运行大盘趋势）；
 * 2. {@link #STREAM_PROGRESS_HANDLER}：固定延迟多步流式日志与协作取消演示（默认暂停，触发后可直观观察 SSE 实时日志）；
 * 3. {@link #RETRY_RECONCILE_HANDLER}：定时模拟对账与可控瞬时失败重试演示（默认暂停，支持在控制台一键测试自动退避重试）。
 * </p>
 *
 * @author Ateng
 * @since 2027-01-01
 */
public class SolidJobDemoShowcaseHandlers {

    /**
     * 节点健康巡检示范任务处理器名称
     */
    public static final String HEALTH_CHECK_HANDLER = "solid.demo.heartbeat.health";

    /**
     * 分步流式日志与取消示范任务处理器名称
     */
    public static final String STREAM_PROGRESS_HANDLER = "solid.demo.stream.progress";

    /**
     * 模拟对账与自动重试示范任务处理器名称
     */
    public static final String RETRY_RECONCILE_HANDLER = "solid.demo.retry.reconcile";

    /**
     * 定时采集宿主 JVM 与调度上下文健康指标，持续验证定时 CRON 调度与大盘吞吐统计。
     *
     * @param context 任务执行上下文
     * @param params  可选巡检参数（为空时回退默认服务名与完整 JVM 指标采集）
     * @return 结构化健康摘要 JSON
     */
    @AtengJob(
            name = HEALTH_CHECK_HANDLER,
            displayName = "Solid 节点健康巡检（CRON）",
            description = "每 5 分钟采集宿主 JVM 堆内存与活跃线程指标（零副作用定时演示任务，持续驱动运行大盘）",
            tenantId = "${ateng.solid.ext.job.demo-tenant-id:default}",
            cron = "0 */5 * * * *",
            zoneId = "Asia/Shanghai",
            defaultParams = "{\"targetService\":\"ateng-solid-server\",\"includeJvmMetrics\":true}",
            overlappingPolicy = OverlappingPolicy.SKIP,
            timeoutMs = 15_000L,
            enabled = true
    )
    public JobResult checkNodeHealth(JobContext context, HealthCheckParams params) {
        String targetService = (params != null && StringUtils.hasText(params.targetService()))
                ? params.targetService().trim()
                : "ateng-solid-server";
        boolean includeJvm = params == null || !Boolean.FALSE.equals(params.includeJvmMetrics());

        Runtime runtime = Runtime.getRuntime();
        long heapUsedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L);
        long heapMaxMb = runtime.maxMemory() / (1024L * 1024L);
        int processors = runtime.availableProcessors();
        int activeThreads = Thread.activeCount();

        context.log().info(
                "开始节点健康巡检: service={}, tenantId={}, workerGroup={}, attempt={}",
                targetService, context.tenantId(), context.workerGroup(), context.attempt()
        );
        if (includeJvm) {
            context.log().info(
                    "JVM 运行态采样: heapUsedMb={}, heapMaxMb={}, cpuCores={}, activeThreads={}",
                    heapUsedMb, heapMaxMb, processors, activeThreads
            );
        }

        String safeService = escapeJson(targetService);
        String outputJson = "{\"status\":\"UP\",\"service\":\"" + safeService
                + "\",\"heapUsedMb\":" + heapUsedMb
                + ",\"heapMaxMb\":" + heapMaxMb
                + ",\"cpuCores\":" + processors
                + ",\"activeThreads\":" + activeThreads + "}";
        return JobResult.ok("节点健康巡检正常: " + targetService, outputJson);
    }

    /**
     * 模拟分步批处理流式输出进度日志，并在每步检测协作取消信号，供观察 SSE 实时日志与在线中止。
     *
     * @param context 任务执行上下文
     * @param params  可选批处理步数与步间休眠毫秒参数
     * @return 执行完成或协作取消摘要
     * @throws InterruptedException 线程被外部中断时转为取消结果
     */
    @AtengJob(
            name = STREAM_PROGRESS_HANDLER,
            displayName = "Solid 分步进度流式日志（固定延迟）",
            description = "分步输出实时百分比进度并响应协作取消信号（默认暂停，建议在控制台手工触发观看 SSE 日志流）",
            tenantId = "${ateng.solid.ext.job.demo-tenant-id:default}",
            fixedDelayMs = 600_000L,
            defaultParams = "{\"batchName\":\"demo-sync-batch\",\"totalSteps\":5,\"stepIntervalMs\":500}",
            overlappingPolicy = OverlappingPolicy.SKIP,
            timeoutMs = 60_000L,
            enabled = false
    )
    public JobResult runStreamProgress(JobContext context, StreamProgressParams params) {
        String batchName = (params != null && StringUtils.hasText(params.batchName()))
                ? params.batchName().trim()
                : "demo-sync-batch";
        // 限制演示步数与步间等待上限，防止误填超大参数长时间占用执行器线程
        int totalSteps = (params != null && params.totalSteps() != null && params.totalSteps() > 0)
                ? Math.min(params.totalSteps(), 20)
                : 5;
        int stepIntervalMs = (params != null && params.stepIntervalMs() != null && params.stepIntervalMs() >= 0)
                ? Math.min(params.stepIntervalMs(), 3_000)
                : 500;

        context.log().info(
                "启动分步进度演示任务: batch={}, totalSteps={}, stepIntervalMs={}, tenantId={}",
                batchName, totalSteps, stepIntervalMs, context.tenantId()
        );

        int completed = 0;
        for (int step = 1; step <= totalSteps; step++) {
            if (context.isCancelled()) {
                context.log().warn("收到协作取消信号，任务提前中止: batch={}, completed={}/{}", batchName, completed, totalSteps);
                return JobResult.failed("CANCELLED", "任务在步骤 " + step + "/" + totalSteps + " 被协作中止");
            }
            int percent = (step * 100) / totalSteps;
            context.log().info("[{}/{}] ({}%) 正在处理批次 {}", step, totalSteps, percent, batchName);
            completed = step;
            if (step < totalSteps && stepIntervalMs > 0) {
                try {
                    Thread.sleep(stepIntervalMs);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    context.log().warn("执行线程被中断，结束剩余步骤: completed={}/{}", completed, totalSteps);
                    return JobResult.failed("INTERRUPTED", "任务在步骤 " + step + "/" + totalSteps + " 被中断");
                }
            }
        }

        String outputJson = "{\"batchName\":\"" + escapeJson(batchName)
                + "\",\"completedSteps\":" + completed
                + ",\"totalSteps\":" + totalSteps + "}";
        return JobResult.ok("分步流式任务完成: " + batchName, outputJson);
    }

    /**
     * 模拟业务日终对账与可控瞬时失败重试：当 {@code simulateTransientError=true} 时首轮主动失败并在第 2 次重试自愈。
     *
     * @param context 任务执行上下文
     * @param params  可选业务日期、模拟瞬时故障开关与核对笔数
     * @return 对账成功摘要或首轮模拟瞬时失败结果
     */
    @AtengJob(
            name = RETRY_RECONCILE_HANDLER,
            displayName = "Solid 模拟对账与重试演示（CRON）",
            description = "演示定时业务对账与失败退避自动重试（开启 simulateTransientError 可在首轮失败后自动重试恢复）",
            tenantId = "${ateng.solid.ext.job.demo-tenant-id:default}",
            cron = "0 0 * * * *",
            zoneId = "Asia/Shanghai",
            defaultParams = "{\"bizDate\":\"2027-01-01\",\"simulateTransientError\":false,\"recordCount\":120}",
            overlappingPolicy = OverlappingPolicy.SKIP,
            maxRetries = 2,
            retryBackoffMs = 3_000L,
            timeoutMs = 30_000L,
            enabled = false
    )
    public JobResult runRetryReconcile(JobContext context, ReconcileParams params) {
        String bizDate = (params != null && StringUtils.hasText(params.bizDate()))
                ? params.bizDate().trim()
                : "2027-01-01";
        boolean simulateError = params != null && Boolean.TRUE.equals(params.simulateTransientError());
        int recordCount = (params != null && params.recordCount() != null && params.recordCount() > 0)
                ? Math.min(params.recordCount(), 100_000)
                : 120;

        context.log().info(
                "开始模拟日终对账: bizDate={}, recordCount={}, attempt={}, simulateTransientError={}",
                bizDate, recordCount, context.attempt(), simulateError
        );

        // 首轮按开关模拟可恢复瞬时抖动，后续重试自动通过以验证调度中心重试状态机
        if (simulateError && context.attempt() <= 1) {
            context.log().warn("模拟上游通道瞬时超时（attempt={}），将由调度中心按退避策略自动重试", context.attempt());
            return JobResult.failed("SIMULATED_TRANSIENT_ERROR", "模拟第 1 次执行瞬时故障，等待自动重试恢复");
        }

        context.log().info("对账核验完成: bizDate={}, matched={}, diff=0, attempt={}", bizDate, recordCount, context.attempt());
        String outputJson = "{\"bizDate\":\"" + escapeJson(bizDate)
                + "\",\"matchedCount\":" + recordCount
                + ",\"diffCount\":0,\"attempt\":" + context.attempt() + "}";
        return JobResult.ok("模拟对账通过: " + bizDate, outputJson);
    }

    private static String escapeJson(String raw) {
        return raw.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /**
     * 节点健康巡检强类型入参 DTO。
     *
     * @param targetService     待标注的目标服务名（默认 {@code ateng-solid-server}）
     * @param includeJvmMetrics 是否输出 JVM 堆内存与线程采样日志（默认 {@code true}）
     */
    public record HealthCheckParams(String targetService, Boolean includeJvmMetrics) {
    }

    /**
     * 分步流式日志强类型入参 DTO。
     *
     * @param batchName      演示批次名称
     * @param totalSteps     总步骤数（1 ~ 20，默认 5）
     * @param stepIntervalMs 每步间隔毫秒（0 ~ 3000，默认 500）
     */
    public record StreamProgressParams(String batchName, Integer totalSteps, Integer stepIntervalMs) {
    }

    /**
     * 模拟对账与重试强类型入参 DTO。
     *
     * @param bizDate                对账业务日期（如 {@code 2027-01-01}）
     * @param simulateTransientError 是否在第 1 次执行时模拟瞬时失败以触发自动重试（默认 {@code false}）
     * @param recordCount            模拟核对笔数（1 ~ 100000，默认 120）
     */
    public record ReconcileParams(String bizDate, Boolean simulateTransientError, Integer recordCount) {
    }
}
