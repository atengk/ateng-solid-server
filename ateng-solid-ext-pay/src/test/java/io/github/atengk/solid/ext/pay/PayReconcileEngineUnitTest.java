package io.github.atengk.solid.ext.pay;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.atengk.boot.pay.core.bill.PayBillParser;
import io.github.atengk.boot.pay.model.bill.PayBillEntry;
import io.github.atengk.solid.ext.pay.entity.ExtPayMerchant;
import io.github.atengk.solid.ext.pay.entity.ExtPayOrder;
import io.github.atengk.solid.ext.pay.entity.ExtPayRefund;
import io.github.atengk.solid.ext.pay.mapper.ExtPayMerchantMapper;
import io.github.atengk.solid.ext.pay.properties.SolidExtPayProperties;
import io.github.atengk.solid.ext.pay.scheduler.PayReconcileScheduler;
import io.github.atengk.solid.ext.pay.service.PayReconcileService;
import io.github.atengk.solid.ext.pay.support.MockPayBillGenerator;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link MockPayBillGenerator}、{@link PayBillParser}（CSV/GZIP/ZIP）与 {@link PayReconcileScheduler} 单元测试。
 *
 * @author Ateng
 * @since 2026-12-17
 */
class PayReconcileEngineUnitTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-17T02:30:00Z"), ZoneOffset.UTC);

    @BeforeAll
    static void initTableInfo() {
        if (TableInfoHelper.getTableInfo(ExtPayMerchant.class) == null) {
            TableInfoHelper.initTableInfo(
                    new MapperBuilderAssistant(new MybatisConfiguration(), ""), ExtPayMerchant.class);
        }
    }

    @Test
    @DisplayName("MOCK 对账单生成器输出的 CSV（含 5 类差异注入）可被 PayBillParser 流式完整解析")
    void shouldGenerateAndStreamParseMockBillWithFaults() throws Exception {
        MockPayBillGenerator generator = new MockPayBillGenerator();
        PayBillParser parser = new PayBillParser();

        ExtPayOrder paid1 = new ExtPayOrder();
        paid1.setPayOrderNo("PO_1");
        paid1.setPaidAmount(new BigDecimal("10.00"));
        paid1.setTotalAmount(new BigDecimal("10.00"));
        paid1.setPayTime(LocalDateTime.of(2026, 12, 16, 10, 0, 0));
        paid1.setSubject("测试商品1");

        ExtPayOrder paid2 = new ExtPayOrder();
        paid2.setPayOrderNo("PO_2");
        paid2.setPaidAmount(new BigDecimal("20.00"));
        paid2.setTotalAmount(new BigDecimal("20.00"));
        paid2.setPayTime(LocalDateTime.of(2026, 12, 16, 11, 0, 0));
        paid2.setSubject("测试商品2");

        ExtPayOrder waiting = new ExtPayOrder();
        waiting.setPayOrderNo("PO_WAIT");
        waiting.setTotalAmount(new BigDecimal("5.00"));
        waiting.setSubject("待支付补账");

        ExtPayRefund refund = new ExtPayRefund();
        refund.setPayOrderNo("PO_2");
        refund.setRefundNo("RF_1");
        refund.setRefundAmount(new BigDecimal("3.00"));
        refund.setRefundTime(LocalDateTime.of(2026, 12, 16, 12, 0, 0));

        MockPayBillGenerator.MockBillFaultOptions faults = new MockPayBillGenerator.MockBillFaultOptions(
                true, true, true, true, true
        );
        byte[] csvBytes;
        try (InputStream in = generator.generateCsvStream(
                "2026-12-16", "ALL", List.of(paid1, paid2), List.of(refund), List.of(waiting), faults)) {
            csvBytes = in.readAllBytes();
        }

        List<PayBillEntry> entries = new ArrayList<>();
        parser.parse(new ByteArrayInputStream(csvBytes), StandardCharsets.UTF_8, entries::add);
        assertThat(entries).hasSize(4); // paid2(改金额) + channelOnly + statusMismatch + refund(改金额)

        // 验证 GZIP 压缩流解析
        ByteArrayOutputStream gzOut = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(gzOut)) {
            gz.write(csvBytes);
        }
        List<PayBillEntry> gzEntries = new ArrayList<>();
        parser.parse(new ByteArrayInputStream(gzOut.toByteArray()), StandardCharsets.UTF_8, gzEntries::add);
        assertThat(gzEntries).hasSize(4);

        // 验证 ZIP 压缩流解析
        ByteArrayOutputStream zipOut = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(zipOut, StandardCharsets.UTF_8)) {
            zip.putNextEntry(new ZipEntry("2026-12-16_bill.csv"));
            zip.write(csvBytes);
            zip.closeEntry();
        }
        List<PayBillEntry> zipEntries = new ArrayList<>();
        parser.parse(new ByteArrayInputStream(zipOut.toByteArray()), StandardCharsets.UTF_8, zipEntries::add);
        assertThat(zipEntries).hasSize(4);
    }

    @Test
    @DisplayName("每日 02:30 自动对账调度器仅扫描启用态真实渠道商户并执行 T-1 对账")
    @SuppressWarnings("unchecked")
    void shouldScanOnlyEnabledRealChannelMerchants() {
        ExtPayMerchantMapper merchantMapper = mock(ExtPayMerchantMapper.class);
        PayReconcileService reconcileService = mock(PayReconcileService.class);
        SolidExtPayProperties props = new SolidExtPayProperties();
        props.setEnabled(true);
        props.setReconcileEnabled(true);

        ExtPayMerchant wx = new ExtPayMerchant();
        wx.setId(11L);
        wx.setTenantId(0L);
        wx.setMerchantCode("wx-prod");
        wx.setChannelType("WECHAT_PAY");
        when(merchantMapper.selectList(any())).thenReturn(List.of(wx));

        PayReconcileScheduler scheduler = new PayReconcileScheduler(
                merchantMapper, reconcileService, props, mock(ObjectProvider.class), FIXED_CLOCK);
        PayReconcileScheduler.ReconcileScanSummary summary = scheduler.runDailyReconcile();

        assertThat(summary.lockAcquired()).isTrue();
        assertThat(summary.totalMerchants()).isEqualTo(1);
        assertThat(summary.succeededCount()).isEqualTo(1);
        assertThat(summary.failedCount()).isZero();
        verify(reconcileService).triggerChannelDownloadForTenantMerchant(0L, 11L, "2026-12-16");
    }
}
