package io.github.atengk.solid.ext.job.handler;

import io.github.atengk.job.core.handler.JobContext;
import io.github.atengk.job.core.model.JobResult;
import io.github.atengk.job.spring.annotation.AtengJob;
import org.springframework.util.StringUtils;

/**
 * 分布式任务调度扩展内置零副作用回显示范处理器（受 {@code ateng.solid.ext.job.demo-handlers-enabled=true} 控制，生产环境禁止开启）。
 * <p>
 * 用于演示标准带强类型 DTO 入参的 {@link AtengJob} 注解处理器声明、结构化实时日志写入及 JSON 结果摘要回写。
 * </p>
 *
 * @author Ateng
 * @since 2027-01-01
 */
public class SolidJobDemoEchoHandler {

    /**
     * 演示处理器唯一注册名称
     */
    public static final String HANDLER_NAME = "solid.demo.echo";

    /**
     * 执行无副作用回显任务，记录执行上下文日志并返回精简 JSON 摘要。
     *
     * @param context 任务执行上下文
     * @param params  可选强类型回显入参（为空时使用默认消息）
     * @return 执行结果摘要
     */
    @AtengJob(
            name = HANDLER_NAME,
            displayName = "Solid 演示回显任务",
            description = "ateng-solid 零副作用分布式调度回显示范处理器（仅限开发联调与自动化验收）",
            tenantId = "${ateng.solid.ext.job.demo-tenant-id:default}",
            defaultParams = "{\"message\":\"hello-ateng-solid\",\"repeat\":3}"
    )
    public JobResult execute(JobContext context, EchoParams params) {
        String message = (params != null && StringUtils.hasText(params.message()))
                ? params.message().trim()
                : "hello-ateng-solid";
        int repeat = (params != null && params.repeat() != null && params.repeat() > 0)
                ? Math.min(params.repeat(), 10)
                : 1;

        context.log().info(
                "开始执行演示回显任务: executionId={}, tenantId={}, workerGroup={}, repeat={}",
                context.executionId(), context.tenantId(), context.workerGroup(), repeat
        );
        for (int i = 1; i <= repeat; i++) {
            if (context.isCancelled()) {
                context.log().warn("检测到协作取消信号，提前结束回显循环: step={}/{}", i, repeat);
                return JobResult.failed("CANCELLED", "任务已被中止");
            }
            context.log().info("[{}/{}] echo: {}", i, repeat, message);
        }
        String safeMessage = message.replace("\\", "\\\\").replace("\"", "\\\"");
        String outputJson = "{\"echo\":\"" + safeMessage + "\",\"repeat\":" + repeat + "}";
        return JobResult.ok("回显完成", outputJson);
    }

    /**
     * 演示回显处理器强类型入参 DTO（由 {@code ateng-job} 自动推导控制台表单 JSON Schema）。
     *
     * @param message 回显文本内容
     * @param repeat  重复输出日志次数（1 ~ 10，默认 1）
     */
    public record EchoParams(String message, Integer repeat) {
    }
}
