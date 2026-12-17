package io.github.atengk.solid.ext.pay.support;

import io.github.atengk.solid.ext.pay.entity.ExtPayOrder;
import io.github.atengk.solid.ext.pay.entity.ExtPayRefund;
import org.springframework.util.StringUtils;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * {@code MOCK} 通道标准 UTF-8 CSV 对账单流生成器（支持按选项注入 5 类标准差异行用于沙箱演练与离线测试）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
public class MockPayBillGenerator {

    private static final String HEADER =
            "交易时间,交易订单号,商户订单号,商户退款单号,refund_id,交易类型,交易状态,订单金额,应结订单金额,退款金额,手续费,商品名称\n";
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final BigDecimal ONE_CENT = new BigDecimal("0.01");

    /**
     * 基于本地当日成功订单、成功退款单及可选待支付候选订单生成供 {@code PayBillParser} 流式解析的 CSV 输入流。
     *
     * @param billDate         对账日期 {@code yyyy-MM-dd}
     * @param billType         账单类型（{@code ALL} / {@code SUCCESS} / {@code REFUND}）
     * @param paidOrders       本地当日 {@code SUCCESS} 支付单
     * @param successRefunds   本地当日 {@code SUCCESS} 退款单
     * @param nonSuccessOrders 当日非 {@code SUCCESS} 候选支付单（用于 {@code injectStatusMismatch}）
     * @param faultOptions     差异注入开关
     * @return UTF-8 CSV 字节流
     */
    public InputStream generateCsvStream(
            String billDate,
            String billType,
            List<ExtPayOrder> paidOrders,
            List<ExtPayRefund> successRefunds,
            List<ExtPayOrder> nonSuccessOrders,
            MockBillFaultOptions faultOptions
    ) {
        MockBillFaultOptions options = faultOptions != null ? faultOptions : MockBillFaultOptions.NONE;
        boolean includePayments = !"REFUND".equalsIgnoreCase(billType);
        boolean includeRefunds = !"SUCCESS".equalsIgnoreCase(billType);

        StringBuilder csv = new StringBuilder(1024);
        csv.append(HEADER);

        if (includePayments) {
            boolean dropped = false;
            boolean alteredAmount = false;
            for (ExtPayOrder order : paidOrders) {
                if (options.dropLocal() && !dropped) {
                    dropped = true;
                    continue;
                }
                BigDecimal amount = order.getPaidAmount() != null ? order.getPaidAmount() : order.getTotalAmount();
                if (options.amountMismatch() && !alteredAmount && amount != null) {
                    amount = amount.add(ONE_CENT);
                    alteredAmount = true;
                }
                String timeText = order.getPayTime() != null ? order.getPayTime().format(TIME_FMT) : billDate + " 12:00:00";
                String txNo = StringUtils.hasText(order.getChannelTradeNo())
                        ? order.getChannelTradeNo()
                        : "MOCK_TX_" + order.getPayOrderNo();
                appendRow(csv, timeText, txNo, order.getPayOrderNo(), "", "", "MOCK", "SUCCESS",
                        fmtMoney(amount), fmtMoney(amount), "0.00", "0.00", sanitizeCsv(order.getSubject()));
            }
            if (options.channelOnly()) {
                String phantomNo = "PO_MOCK_ONLY_" + billDate.replace("-", "");
                appendRow(csv, billDate + " 15:00:00", "MOCK_TX_ONLY_" + billDate.replace("-", ""),
                        phantomNo, "", "", "MOCK", "SUCCESS", "9.99", "9.99", "0.00", "0.00", "模拟渠道多出订单");
            }
            if (options.statusMismatch() && nonSuccessOrders != null && !nonSuccessOrders.isEmpty()) {
                ExtPayOrder candidate = nonSuccessOrders.getFirst();
                BigDecimal amount = candidate.getTotalAmount() != null ? candidate.getTotalAmount() : BigDecimal.ONE;
                appendRow(csv, billDate + " 16:00:00", "MOCK_TX_FIX_" + candidate.getPayOrderNo(),
                        candidate.getPayOrderNo(), "", "", "MOCK", "SUCCESS",
                        fmtMoney(amount), fmtMoney(amount), "0.00", "0.00", sanitizeCsv(candidate.getSubject()));
            }
        }

        if (includeRefunds) {
            boolean alteredRefund = false;
            if (successRefunds != null) {
                for (ExtPayRefund refund : successRefunds) {
                    BigDecimal refAmt = refund.getRefundAmount() != null ? refund.getRefundAmount() : BigDecimal.ZERO;
                    if (options.refundMismatch() && !alteredRefund) {
                        refAmt = refAmt.add(ONE_CENT);
                        alteredRefund = true;
                    }
                    String timeText = refund.getRefundTime() != null
                            ? refund.getRefundTime().format(TIME_FMT)
                            : billDate + " 14:00:00";
                    String refId = StringUtils.hasText(refund.getChannelRefundNo())
                            ? refund.getChannelRefundNo()
                            : "MOCK_RF_" + refund.getRefundNo();
                    appendRow(csv, timeText, "MOCK_TX_" + refund.getPayOrderNo(), refund.getPayOrderNo(),
                            refund.getRefundNo(), refId, "退款", "REFUND",
                            "0.00", "0.00", fmtMoney(refAmt), "0.00", "模拟原路退款");
                }
            }
            if (options.refundMismatch() && !alteredRefund) {
                String phantomRef = "RF_MOCK_ONLY_" + billDate.replace("-", "");
                appendRow(csv, billDate + " 17:00:00", "MOCK_TX_RF_ONLY", "PO_MOCK_RF_ONLY",
                        phantomRef, "MOCK_RF_ONLY", "退款", "REFUND",
                        "0.00", "0.00", "1.00", "0.00", "模拟退款差异行");
            }
        }

        return new ByteArrayInputStream(csv.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void appendRow(
            StringBuilder csv,
            String tradeTime,
            String transactionId,
            String outTradeNo,
            String outRefundNo,
            String refundId,
            String tradeType,
            String tradeState,
            String totalAmount,
            String settlementAmount,
            String refundAmount,
            String serviceFee,
            String subject
    ) {
        csv.append(tradeTime).append(',')
                .append(transactionId).append(',')
                .append(outTradeNo).append(',')
                .append(outRefundNo).append(',')
                .append(refundId).append(',')
                .append(tradeType).append(',')
                .append(tradeState).append(',')
                .append(totalAmount).append(',')
                .append(settlementAmount).append(',')
                .append(refundAmount).append(',')
                .append(serviceFee).append(',')
                .append(subject)
                .append('\n');
    }

    private static String fmtMoney(BigDecimal val) {
        return (val != null ? val : BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String sanitizeCsv(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "MOCK订单";
        }
        return raw.replace(",", " ").replace("\r", " ").replace("\n", " ").trim();
    }

    /**
     * {@code MOCK} 对账单差异注入选项（仅沙箱与离线测试使用）。
     *
     * @param channelOnly    是否注入渠道多出单
     * @param dropLocal      是否省略一笔本地成功单
     * @param amountMismatch 是否篡改一笔本地成功单金额
     * @param statusMismatch 是否将一笔非成功本地单输出为渠道成功
     * @param refundMismatch 是否注入退款金额不一致或多余退款行
     */
    public record MockBillFaultOptions(
            boolean channelOnly,
            boolean dropLocal,
            boolean amountMismatch,
            boolean statusMismatch,
            boolean refundMismatch
    ) {
        public static final MockBillFaultOptions NONE =
                new MockBillFaultOptions(false, false, false, false, false);
    }
}
