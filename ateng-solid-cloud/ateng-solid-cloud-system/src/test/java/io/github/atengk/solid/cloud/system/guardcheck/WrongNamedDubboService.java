package io.github.atengk.solid.cloud.system.guardcheck;

import org.apache.dubbo.config.annotation.DubboService;

/**
 * 架构守卫自检反样本：标注 {@link DubboService} 但未以 {@code DubboFacade} 结尾。
 *
 * @author Ateng
 * @since 2026-11-29
 */
@DubboService
public final class WrongNamedDubboService {
}
