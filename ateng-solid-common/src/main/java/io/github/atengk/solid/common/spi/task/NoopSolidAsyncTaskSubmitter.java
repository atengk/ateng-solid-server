package io.github.atengk.solid.common.spi.task;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;

/**
 * {@link SolidAsyncTaskSubmitter} 的未启用兜底实现。
 * <p>
 * 当 {@code ateng-solid-ext-task-center} 扩展停用或被脚手架物理裁剪时自动生效，
 * 通过 {@link #isAvailable()} 返回 {@code false}，并在被误调用 {@link #submit} 时显式抛出 503 防止静默吞任务。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class NoopSolidAsyncTaskSubmitter implements SolidAsyncTaskSubmitter {

    @Override
    public boolean isAvailable() {
        return false;
    }

    @Override
    public Long submit(AsyncTaskSubmitCommand command) {
        throw new BusinessException(CommonResultCode.SERVICE_UNAVAILABLE, "异步任务中心未启用");
    }
}
