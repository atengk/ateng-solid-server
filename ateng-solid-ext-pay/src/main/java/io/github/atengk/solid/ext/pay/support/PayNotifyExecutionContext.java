package io.github.atengk.solid.ext.pay.support;

/**
 * 同步回调处理线程内结果采集上下文（配合 {@code PayCallbackListener} 回传精确事件类型、单号与处理状态）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public final class PayNotifyExecutionContext {

    private static final ThreadLocal<Capture> HOLDER = new ThreadLocal<>();

    private PayNotifyExecutionContext() {
    }

    /**
     * 开启当前线程的回调结果采集窗口。
     */
    public static void begin() {
        HOLDER.set(new Capture());
    }

    /**
     * 读取当前线程采集对象（可能为 {@code null}）。
     *
     * @return 当前采集对象
     */
    public static Capture current() {
        return HOLDER.get();
    }

    /**
     * 结束并强制清理当前线程采集窗口（防线程池串染）。
     *
     * @return 本次采集快照
     */
    public static Capture endAndClear() {
        Capture capture = HOLDER.get();
        HOLDER.remove();
        return capture;
    }

    /**
     * 单次回调执行过程采集快照。
     */
    public static final class Capture {
        private boolean listenerInvoked;
        private String notifyEventType;
        private String payOrderNo;
        private String refundNo;
        private String channelTradeNo;
        private String processStatus;
        private String errorMessage;

        public boolean isListenerInvoked() {
            return listenerInvoked;
        }

        public String getNotifyEventType() {
            return notifyEventType;
        }

        public String getPayOrderNo() {
            return payOrderNo;
        }

        public String getRefundNo() {
            return refundNo;
        }

        public String getChannelTradeNo() {
            return channelTradeNo;
        }

        public String getProcessStatus() {
            return processStatus;
        }

        public String getErrorMessage() {
            return errorMessage;
        }

        public void record(
                String notifyEventType,
                String payOrderNo,
                String refundNo,
                String channelTradeNo,
                String processStatus,
                String errorMessage
        ) {
            this.listenerInvoked = true;
            this.notifyEventType = notifyEventType;
            this.payOrderNo = payOrderNo;
            this.refundNo = refundNo;
            this.channelTradeNo = channelTradeNo;
            this.processStatus = processStatus;
            this.errorMessage = errorMessage;
        }
    }
}
