package io.github.atengk.solid.ext.job.local.spi;

import io.github.atengk.boot.job.local.model.JobContext;

import java.util.Map;

/**
 * 动态定时任务白名单处理器扩展 SPI。
 * <p>
 * 后台动态任务只能按唯一不可变 {@code handlerCode} 绑定容器中受管的 {@link SolidLocalJobHandler} 实现，
 * 彻底杜绝自由文本反射或表达式注入风险。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-08
 */
public interface SolidLocalJobHandler {

    /**
     * 获取全局唯一的不可变处理器编码（仅允许 {@code [a-zA-Z0-9._-]}，长度 {@code 1~100}）。
     *
     * @return 处理器唯一编码
     */
    String getHandlerCode();

    /**
     * 获取控制台展示名称。
     *
     * @return 处理器展示名称
     */
    String getDisplayName();

    /**
     * 获取处理器功能用途与参数说明。
     *
     * @return 说明文案（默认空串）
     */
    default String getDescription() {
        return "";
    }

    /**
     * 获取参数示例 JSON 对象字符串（供管理台新建动态任务时自动填充模板）。
     *
     * @return JSON 对象字符串（默认 {@code "{}"}）
     */
    default String getDefaultParamsExample() {
        return "{}";
    }

    /**
     * 执行白名单任务逻辑。
     *
     * @param context         底座执行上下文（含 {@code traceId}、{@code jobName}、{@code fireTime}、{@code log()} 等）
     * @param effectiveParams 剥离保留键并经顶层浅合并后的不可变有效参数映射（保证非 {@code null}）
     * @return 执行产物摘要字符串、{@code JobResult} 或 {@code null}
     * @throws Exception 业务执行异常
     */
    Object execute(JobContext context, Map<String, Object> effectiveParams) throws Exception;
}
