package io.github.atengk.solid.ext.taskcenter.engine;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.spi.task.SolidAsyncTaskHandler;
import io.github.atengk.solid.ext.taskcenter.enums.ExtTaskCenterResultCode;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 业务域异步任务处理器 {@link SolidAsyncTaskHandler} 白名单注册表，
 * 在启动期校验任务编码格式、权限非空与编码唯一性，供上传校验、任务提交与异步引擎统一检索。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class TaskHandlerRegistry {

    private static final String TASK_CODE_REGEX = "^[a-z0-9][a-z0-9_]{1,63}$";

    private final Map<String, SolidAsyncTaskHandler> handlersByCode;

    /**
     * 基于 Spring 容器中发现的全部异步任务处理器构造不可变注册表。
     *
     * @param handlers 容器中装配的 {@link SolidAsyncTaskHandler} 实例集合
     */
    public TaskHandlerRegistry(Collection<SolidAsyncTaskHandler> handlers) {
        if (handlers == null || handlers.isEmpty()) {
            this.handlersByCode = Collections.emptyMap();
            return;
        }
        Map<String, SolidAsyncTaskHandler> map = new LinkedHashMap<>(handlers.size());
        for (SolidAsyncTaskHandler handler : handlers) {
            if (handler == null) {
                continue;
            }
            String taskCode = handler.getTaskCode();
            if (!StringUtils.hasText(taskCode) || !taskCode.trim().matches(TASK_CODE_REGEX)) {
                throw new IllegalStateException(
                        "异步任务处理器 taskCode 格式非法（须匹配 ^[a-z0-9][a-z0-9_]{1,63}$）: " + taskCode
                );
            }
            String normalizedCode = taskCode.trim();
            if (!StringUtils.hasText(handler.getDisplayName())) {
                throw new IllegalStateException("异步任务处理器 displayName 不能为空: " + normalizedCode);
            }
            if (handler.getTaskType() == null || handler.getCommitMode() == null) {
                throw new IllegalStateException("异步任务处理器 taskType 与 commitMode 不能为空: " + normalizedCode);
            }
            if (!StringUtils.hasText(handler.getRequiredPermission())) {
                throw new IllegalStateException("异步任务处理器 requiredPermission 不能为空: " + normalizedCode);
            }
            SolidAsyncTaskHandler prev = map.put(normalizedCode, handler);
            if (prev != null) {
                throw new IllegalStateException("存在重复注册的异步任务处理器编码: " + normalizedCode);
            }
        }
        this.handlersByCode = Collections.unmodifiableMap(map);
    }

    /**
     * 按唯一任务编码获取处理器；未注册或空编码时抛出 {@code 119002}。
     *
     * @param taskCode 任务编码
     * @return 已注册处理器实例
     */
    public SolidAsyncTaskHandler getRequired(String taskCode) {
        SolidAsyncTaskHandler handler = find(taskCode).orElse(null);
        if (handler == null) {
            throw new BusinessException(
                    ExtTaskCenterResultCode.TASK_CODE_UNSUPPORTED,
                    "不支持的异步任务编码: " + taskCode
            );
        }
        return handler;
    }

    /**
     * 按唯一任务编码查找处理器。
     *
     * @param taskCode 任务编码
     * @return 查找结果容器
     */
    public Optional<SolidAsyncTaskHandler> find(String taskCode) {
        if (!StringUtils.hasText(taskCode)) {
            return Optional.empty();
        }
        return Optional.ofNullable(handlersByCode.get(taskCode.trim()));
    }

    /**
     * 获取全部已纳管的异步任务处理器列表（保持注册顺序）。
     *
     * @return 不可变处理器列表
     */
    public List<SolidAsyncTaskHandler> listAll() {
        return List.copyOf(handlersByCode.values());
    }
}
