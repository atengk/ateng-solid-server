package io.github.atengk.solid.ext.taskcenter;

import org.springframework.context.annotation.Profile;

/**
 * 架构守卫规则 22 正向自检样本：位于 {@code ext.taskcenter} 命名空间内部，
 * 确保物理裁剪 {@code ext-task-center} 模块后 {@code ArchitectureGuardTest} 仍可独立编译通过。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Profile("archguard-never-active")
public final class ArchGuardValidTaskCenterSample {
}
