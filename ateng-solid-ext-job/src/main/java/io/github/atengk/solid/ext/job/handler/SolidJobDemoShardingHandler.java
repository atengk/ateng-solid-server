package io.github.atengk.solid.ext.job.handler;

import io.github.atengk.job.core.handler.JobContext;
import io.github.atengk.job.core.handler.ShardReduceContext;
import io.github.atengk.job.core.handler.ShardTaskContext;
import io.github.atengk.job.core.handler.SimpleShardingJobHandler;
import io.github.atengk.job.core.model.JobResult;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 分布式任务调度扩展内置零副作用动态切片示范处理器（受 {@code ateng.solid.ext.job.demo-handlers-enabled=true} 控制，生产环境禁止开启）。
 * <p>
 * 演示 {@code DynamicSharding} 三阶段状态机（{@code SHARD_MAP} → {@code SHARD_TASK} → {@code SHARD_REDUCE}）：
 * 拆分为 3 个轻量内存分片并由集群节点并发处理，最终以游标分页流式汇总各片计数。
 * </p>
 *
 * @author Ateng
 * @since 2027-01-01
 */
public class SolidJobDemoShardingHandler extends SimpleShardingJobHandler<SolidJobDemoShardingHandler.DemoShardPayload> {

    /**
     * 动态切片演示处理器唯一注册名称
     */
    public static final String HANDLER_NAME = "solid.demo.sharding";

    private final String tenantId;

    /**
     * 默认无参构造器（归属 {@code default} 单租户域）。
     */
    public SolidJobDemoShardingHandler() {
        this("default");
    }

    /**
     * 按宿主多租户域构造动态切片演示处理器（多租户模式下归属平台租户 {@code "0"}）。
     *
     * @param tenantId 目标调度租户域标识
     */
    public SolidJobDemoShardingHandler(String tenantId) {
        this.tenantId = (tenantId != null && !tenantId.isBlank()) ? tenantId.trim() : "default";
    }

    @Override
    public String name() {
        return HANDLER_NAME;
    }

    @Override
    public String tenantId() {
        return tenantId;
    }

    @Override
    public String displayName() {
        return "Solid 演示动态切片任务";
    }

    @Override
    public String description() {
        return "ateng-solid 零副作用 DynamicSharding Map/Process/Reduce 示范处理器（仅限开发联调与自动化验收）";
    }

    @Override
    public Class<DemoShardPayload> shardType() {
        return DemoShardPayload.class;
    }

    @Override
    public boolean reduceEnabled() {
        return true;
    }

    @Override
    protected List<DemoShardPayload> map(JobContext context) {
        context.log().info("开始拆分演示动态分片: executionId={}, tenantId={}",
                context.executionId(), context.tenantId());
        return List.of(
                new DemoShardPayload("bucket-a", 10),
                new DemoShardPayload("bucket-b", 20),
                new DemoShardPayload("bucket-c", 30)
        );
    }

    @Override
    public JobResult process(ShardTaskContext<DemoShardPayload> context) {
        DemoShardPayload payload = context.shard();
        String bucket = payload != null ? payload.bucket() : "unknown";
        int itemCount = payload != null ? payload.itemCount() : 0;
        context.log().info("处理演示分片 [{}/{}]: bucket={}, itemCount={}",
                context.shardIndex() + 1, context.shardTotal(), bucket, itemCount);
        String outputJson = "{\"bucket\":\"" + bucket + "\",\"processed\":" + itemCount + "}";
        return JobResult.ok("分片处理完成: " + bucket, outputJson);
    }

    @Override
    public JobResult reduce(ShardReduceContext context) {
        AtomicInteger shardCounter = new AtomicInteger(0);
        AtomicInteger totalProcessed = new AtomicInteger(0);
        context.forEachOutput(DemoShardOutput.class, (item, output) -> {
            shardCounter.incrementAndGet();
            if (output != null) {
                totalProcessed.addAndGet(output.processed());
            }
        });
        context.log().info("演示分片汇总完成: shards={}, totalProcessed={}",
                shardCounter.get(), totalProcessed.get());
        String summaryJson = "{\"shards\":" + shardCounter.get()
                + ",\"totalProcessed\":" + totalProcessed.get() + "}";
        return JobResult.ok("动态切片汇总完成", summaryJson);
    }

    /**
     * 单个演示分片载荷 DTO。
     *
     * @param bucket    虚拟桶标识
     * @param itemCount 模拟处理条目数
     */
    public record DemoShardPayload(String bucket, int itemCount) {
    }

    /**
     * 单片处理结果反序列化 DTO。
     *
     * @param bucket    虚拟桶标识
     * @param processed 实际处理条目数
     */
    public record DemoShardOutput(String bucket, int processed) {
    }
}
