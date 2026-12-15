package io.github.atengk.solid.common.spi.notice;

/**
 * 站内通知发送口默认无操作降级实现，在未启用 {@code ext-notice} 或已物理裁剪时静默跳过投递。
 *
 * @author Ateng
 * @since 2026-12-15
 */
public class NoopNoticeSendService implements NoticeSendService {

    @Override
    public boolean isAvailable() {
        return false;
    }

    @Override
    public Long sendNotice(NoticeSendCommand command) {
        return null;
    }
}
