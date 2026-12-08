package io.github.atengk.solid.ext.job.local.spi;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.util.StringUtils;

import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 白名单任务处理器启动期只读注册表（自动收集全部 {@link SolidLocalJobHandler} Bean 并拦截重复编码）。
 *
 * @author Ateng
 * @since 2026-12-08
 */
public class SolidLocalJobHandlerRegistry {

    private static final Pattern HANDLER_CODE_PATTERN = Pattern.compile("^[a-zA-Z0-9._-]{1,100}$");

    private final Map<String, SolidLocalJobHandler> handlersByCode;
    private final List<SolidLocalJobHandler> orderedHandlers;

    /**
     * 通过 Spring {@link ObjectProvider} 构造只读注册表。
     *
     * @param handlerProvider 处理器 Bean 提供器
     */
    public SolidLocalJobHandlerRegistry(ObjectProvider<SolidLocalJobHandler> handlerProvider) {
        this(handlerProvider != null ? handlerProvider.orderedStream().toList() : Collections.emptyList());
    }

    /**
     * 通过显式处理器集合构造只读注册表，若发现非法编码或重复编码立即启动期 Fail-Fast。
     *
     * @param handlers 白名单处理器集合
     */
    public SolidLocalJobHandlerRegistry(Collection<SolidLocalJobHandler> handlers) {
        if (handlers == null || handlers.isEmpty()) {
            this.handlersByCode = Collections.emptyMap();
            this.orderedHandlers = Collections.emptyList();
            return;
        }
        Map<String, SolidLocalJobHandler> index = new LinkedHashMap<>(handlers.size());
        for (SolidLocalJobHandler handler : handlers) {
            if (handler == null) {
                continue;
            }
            String rawCode = handler.getHandlerCode();
            if (!StringUtils.hasText(rawCode)) {
                throw new IllegalStateException(
                        "白名单任务处理器 handlerCode 不能为空: " + handler.getClass().getName()
                );
            }
            String code = rawCode.trim();
            if (!HANDLER_CODE_PATTERN.matcher(code).matches()) {
                throw new IllegalStateException(
                        "白名单任务处理器 handlerCode 格式非法（仅限 [a-zA-Z0-9._-] 且长度 1~100）: " + code
                );
            }
            SolidLocalJobHandler existing = index.putIfAbsent(code, handler);
            if (existing != null) {
                throw new IllegalStateException(
                        "检测到重复注册的白名单任务处理器 handlerCode [" + code + "]: "
                                + existing.getClass().getName() + " 与 " + handler.getClass().getName()
                );
            }
        }
        List<SolidLocalJobHandler> sorted = index.values().stream()
                .sorted(Comparator.comparing(h -> h.getHandlerCode().trim()))
                .toList();
        this.handlersByCode = Collections.unmodifiableMap(index);
        this.orderedHandlers = Collections.unmodifiableList(sorted);
    }

    /**
     * 按处理器编码查找对应白名单处理器实现。
     *
     * @param handlerCode 处理器编码
     * @return 处理器 {@link Optional}
     */
    public Optional<SolidLocalJobHandler> findHandler(String handlerCode) {
        if (!StringUtils.hasText(handlerCode)) {
            return Optional.empty();
        }
        return Optional.ofNullable(handlersByCode.get(handlerCode.trim()));
    }

    /**
     * 判断指定处理器编码是否已在当前节点容器注册。
     *
     * @param handlerCode 处理器编码
     * @return 是否已注册
     */
    public boolean contains(String handlerCode) {
        return findHandler(handlerCode).isPresent();
    }

    /**
     * 获取按编码升序排列的只读处理器清单。
     *
     * @return 只读处理器列表
     */
    public List<SolidLocalJobHandler> listHandlers() {
        return orderedHandlers;
    }
}
