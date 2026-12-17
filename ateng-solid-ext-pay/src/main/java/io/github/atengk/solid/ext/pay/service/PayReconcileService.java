package io.github.atengk.solid.ext.pay.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.context.UserContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.pay.core.PayTemplate;
import io.github.atengk.boot.pay.core.bill.PayBillParser;
import io.github.atengk.boot.pay.enums.PayChannel;
import io.github.atengk.boot.pay.exception.PayException;
import io.github.atengk.boot.pay.model.bill.PayBillDownloadRequest;
import io.github.atengk.boot.pay.model.bill.PayBillEntry;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.pay.PayChannelType;
import io.github.atengk.solid.common.spi.pay.PayOrderDetailResult;
import io.github.atengk.solid.common.spi.pay.PayOrderQueryCommand;
import io.github.atengk.solid.common.spi.pay.PayOrderState;
import io.github.atengk.solid.common.spi.pay.PayRefundQueryCommand;
import io.github.atengk.solid.common.spi.pay.PayRefundResult;
import io.github.atengk.solid.common.spi.pay.PayRefundState;
import io.github.atengk.solid.ext.pay.entity.ExtPayMerchant;
import io.github.atengk.solid.ext.pay.entity.ExtPayOrder;
import io.github.atengk.solid.ext.pay.entity.ExtPayReconcileBatch;
import io.github.atengk.solid.ext.pay.entity.ExtPayReconcileDiff;
import io.github.atengk.solid.ext.pay.entity.ExtPayRefund;
import io.github.atengk.solid.ext.pay.enums.ExtPayResultCode;
import io.github.atengk.solid.ext.pay.mapper.ExtPayMerchantMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayOrderMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayReconcileBatchMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayReconcileDiffMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayRefundMapper;
import io.github.atengk.solid.ext.pay.properties.SolidExtPayProperties;
import io.github.atengk.solid.ext.pay.request.PayReconcileBatchPageQuery;
import io.github.atengk.solid.ext.pay.request.PayReconcileDiffHandleRequest;
import io.github.atengk.solid.ext.pay.request.PayReconcileDiffPageQuery;
import io.github.atengk.solid.ext.pay.request.PayReconcileTriggerRequest;
import io.github.atengk.solid.ext.pay.support.MockPayBillGenerator;
import io.github.atengk.solid.ext.pay.support.PayLogicalKeySupport;
import io.github.atengk.solid.ext.pay.support.PayNoGenerator;
import io.github.atengk.solid.ext.pay.vo.PayReconcileBatchVO;
import io.github.atengk.solid.ext.pay.vo.PayReconcileDiffVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 三源统一流式日终对账与 5 类差异复核补账/人工核销服务（零 Servlet 依赖、严守无长事务）。
 * <p>
 * 统一汇流 {@code CHANNEL_DOWNLOAD}、{@code MOCK_GENERATE} 与 {@code MANUAL_UPLOAD} 三种账单源，
 * 全程交由底座 {@link PayBillParser} 以 {@code O(1)} 内存流式逐行比对；
 * 重跑对账严守批次不可变性（旧批次仅将 {@code is_latest} 置 {@code 0}）。
 * </p>
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
public class PayReconcileService {

    public static final String SOURCE_CHANNEL_DOWNLOAD = "CHANNEL_DOWNLOAD";
    public static final String SOURCE_MOCK_GENERATE = "MOCK_GENERATE";
    public static final String SOURCE_MANUAL_UPLOAD = "MANUAL_UPLOAD";

    public static final String BATCH_RUNNING = "RUNNING";
    public static final String BATCH_MATCHED = "MATCHED";
    public static final String BATCH_HAS_DIFF = "HAS_DIFF";
    public static final String BATCH_FAILED = "FAILED";

    public static final String DIFF_CHANNEL_ONLY = "CHANNEL_ONLY";
    public static final String DIFF_LOCAL_ONLY = "LOCAL_ONLY";
    public static final String DIFF_AMOUNT_MISMATCH = "AMOUNT_MISMATCH";
    public static final String DIFF_STATUS_MISMATCH = "STATUS_MISMATCH";
    public static final String DIFF_REFUND_MISMATCH = "REFUND_MISMATCH";

    public static final String HANDLE_PENDING = "PENDING";
    public static final String HANDLE_AUTO_FIXED = "AUTO_FIXED";
    public static final String HANDLE_HANDLED = "HANDLED";
    public static final String HANDLE_IGNORED = "IGNORED";

    private static final DateTimeFormatter BATCH_TIME_FMT = DateTimeFormatter.ofPattern("yyMMddHHmmss");
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final char[] ALPHANUM = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ".toCharArray();
    private static final Set<String> ALLOWED_UPLOAD_EXT = Set.of(".csv", ".zip", ".gz", ".gzip");
    private static final Set<String> ALLOWED_BILL_TYPES = Set.of("ALL", "SUCCESS", "REFUND");

    private final ExtPayMerchantMapper merchantMapper;
    private final ExtPayOrderMapper orderMapper;
    private final ExtPayRefundMapper refundMapper;
    private final ExtPayReconcileBatchMapper batchMapper;
    private final ExtPayReconcileDiffMapper diffMapper;
    private final MockPayBillGenerator mockBillGenerator;
    private final PayGatewayServiceImpl payGatewayService;
    private final PayTradeSettlementService settlementService;
    private final SolidExtPayProperties properties;
    private final Environment environment;
    private final TransactionTemplate txTemplate;
    private final ObjectProvider<PayTemplate> payTemplateProvider;
    private final ObjectProvider<PayBillParser> billParserProvider;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final Clock clock;

    public PayReconcileService(
            ExtPayMerchantMapper merchantMapper,
            ExtPayOrderMapper orderMapper,
            ExtPayRefundMapper refundMapper,
            ExtPayReconcileBatchMapper batchMapper,
            ExtPayReconcileDiffMapper diffMapper,
            MockPayBillGenerator mockBillGenerator,
            PayGatewayServiceImpl payGatewayService,
            PayTradeSettlementService settlementService,
            SolidExtPayProperties properties,
            Environment environment,
            PlatformTransactionManager transactionManager,
            ObjectProvider<PayTemplate> payTemplateProvider,
            ObjectProvider<PayBillParser> billParserProvider,
            ObjectProvider<SolidTenantProperties> tenantPropertiesProvider,
            Clock clock
    ) {
        this.merchantMapper = merchantMapper;
        this.orderMapper = orderMapper;
        this.refundMapper = refundMapper;
        this.batchMapper = batchMapper;
        this.diffMapper = diffMapper;
        this.mockBillGenerator = mockBillGenerator;
        this.payGatewayService = payGatewayService;
        this.settlementService = settlementService;
        this.properties = properties;
        this.environment = environment;
        this.txTemplate = new TransactionTemplate(transactionManager);
        this.payTemplateProvider = payTemplateProvider;
        this.billParserProvider = billParserProvider;
        this.tenantPropertiesProvider = tenantPropertiesProvider;
        this.clock = clock != null ? clock : Clock.systemDefaultZone();
    }

    /**
     * 手动触发指定商户与日期的对账（真实渠道走 {@code CHANNEL_DOWNLOAD}，{@code MOCK} 走 {@code MOCK_GENERATE}）。
     *
     * @param request 触发参数
     * @return 新建对账批次结果
     */
    public PayReconcileBatchVO triggerReconcile(PayReconcileTriggerRequest request) {
        Long tenantId = resolveEffectiveTenantId();
        String billDate = validateBillDate(request.getBillDate());
        String billType = normalizeBillType(request.getBillType());
        ExtPayMerchant merchant = requireMerchantAllowDisabled(tenantId, request.getMerchantId());
        PayChannelType channel = PayLogicalKeySupport.parseChannelTypeStrict(merchant.getChannelType());

        if (channel == PayChannelType.MOCK) {
            if (PayLogicalKeySupport.isProductionProfile(environment) && !properties.isAllowMockInProd()) {
                throw new BusinessException(ExtPayResultCode.PAY_MOCK_FORBIDDEN_IN_PROD);
            }
            MockPayBillGenerator.MockBillFaultOptions faults = new MockPayBillGenerator.MockBillFaultOptions(
                    Boolean.TRUE.equals(request.getInjectChannelOnly()),
                    Boolean.TRUE.equals(request.getInjectDropLocal()),
                    Boolean.TRUE.equals(request.getInjectAmountMismatch()),
                    Boolean.TRUE.equals(request.getInjectStatusMismatch()),
                    Boolean.TRUE.equals(request.getInjectRefundMismatch())
            );
            LocalBillSnapshot local = loadLocalSnapshot(tenantId, merchant.getId(), billDate, billType);
            List<ExtPayOrder> nonSuccessOrders = Boolean.TRUE.equals(request.getInjectStatusMismatch())
                    ? loadNonSuccessOrdersForDay(tenantId, merchant.getId(), billDate)
                    : Collections.emptyList();
            try (InputStream stream = mockBillGenerator.generateCsvStream(
                    billDate, billType, local.paidOrders(), local.successRefunds(), nonSuccessOrders, faults)) {
                return executeStreamingReconcile(
                        tenantId, merchant, billDate, billType, SOURCE_MOCK_GENERATE, local, stream);
            } catch (IOException ex) {
                throw new BusinessException(ExtPayResultCode.PAY_RECONCILE_FILE_INVALID,
                        "生成模拟对账单流失败: " + ex.getMessage(), ex);
            }
        }

        return triggerChannelDownloadInternal(tenantId, merchant, channel, billDate, billType);
    }

    /**
     * 供每日自动对账调度器调用的跨租户渠道账单下载对账入口。
     *
     * @param tenantId   所属租户主键
     * @param merchantId 商户主键
     * @param billDate   账单日期 {@code yyyy-MM-dd}
     * @return 新建批次结果
     */
    public PayReconcileBatchVO triggerChannelDownloadForTenantMerchant(
            Long tenantId,
            Long merchantId,
            String billDate
    ) {
        return TenantContextHolder.runWithTenant(tenantId, () -> {
            ExtPayMerchant merchant = requireMerchantAllowDisabled(tenantId, merchantId);
            PayChannelType channel = PayLogicalKeySupport.parseChannelTypeStrict(merchant.getChannelType());
            return triggerChannelDownloadInternal(tenantId, merchant, channel, validateBillDate(billDate), "ALL");
        });
    }

    /**
     * 上传本地 CSV / ZIP / GZIP 离线对账单并执行流式核对（硬限 {@code <= 20MB}，允许已停用商户历史对账）。
     *
     * @param merchantId       目标商户主键
     * @param billDate         对账日期 {@code yyyy-MM-dd}
     * @param billType         账单类型（默认 {@code ALL}）
     * @param originalFilename 原始上传文件名
     * @param fileSizeBytes    文件字节大小
     * @param inputStream      文件输入流
     * @return 新建对账批次结果
     */
    public PayReconcileBatchVO uploadAndReconcile(
            Long merchantId,
            String billDate,
            String billType,
            String originalFilename,
            long fileSizeBytes,
            InputStream inputStream
    ) {
        Long tenantId = resolveEffectiveTenantId();
        String safeDate = validateBillDate(billDate);
        String safeType = normalizeBillType(billType);
        validateUploadFile(originalFilename, fileSizeBytes, inputStream);

        ExtPayMerchant merchant = requireMerchantAllowDisabled(tenantId, merchantId);
        LocalBillSnapshot local = loadLocalSnapshot(tenantId, merchant.getId(), safeDate, safeType);
        return executeStreamingReconcile(
                tenantId, merchant, safeDate, safeType, SOURCE_MANUAL_UPLOAD, local, inputStream);
    }

    /**
     * 分页查询当前租户对账批次历史。
     *
     * @param query 查询参数
     * @return 标准分页结果
     */
    public PageResult<PayReconcileBatchVO> pageBatches(PayReconcileBatchPageQuery query) {
        Long tenantId = resolveEffectiveTenantId();
        PayReconcileBatchPageQuery safe = query != null ? query : new PayReconcileBatchPageQuery();
        long current = Math.max(1L, safe.getCurrent());
        long size = Math.min(100L, Math.max(1L, safe.getSize()));

        LambdaQueryWrapper<ExtPayReconcileBatch> wrapper = Wrappers.lambdaQuery();
        wrapper.eq(ExtPayReconcileBatch::getTenantId, tenantId);
        PayLogicalKeySupport.applyContainsLike(wrapper, ExtPayReconcileBatch::getBatchNo, safe.getBatchNo());
        if (safe.getMerchantId() != null) {
            wrapper.eq(ExtPayReconcileBatch::getMerchantId, safe.getMerchantId());
        }
        eqIfHasText(wrapper, ExtPayReconcileBatch::getChannelType, safe.getChannelType());
        eqIfHasText(wrapper, ExtPayReconcileBatch::getBillDate, safe.getBillDate());
        eqIfHasText(wrapper, ExtPayReconcileBatch::getBillType, safe.getBillType());
        eqIfHasText(wrapper, ExtPayReconcileBatch::getSourceMode, safe.getSourceMode());
        eqIfHasText(wrapper, ExtPayReconcileBatch::getStatus, safe.getStatus());
        if (Boolean.TRUE.equals(safe.getLatestOnly())) {
            wrapper.eq(ExtPayReconcileBatch::getIsLatest, 1);
        }
        wrapper.orderByDesc(ExtPayReconcileBatch::getCreateTime)
                .orderByDesc(ExtPayReconcileBatch::getId);

        Page<ExtPayReconcileBatch> page = batchMapper.selectPage(new Page<>(current, size), wrapper);
        if (CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(current, size);
        }
        return PayLogicalKeySupport.toPageResult(page, PayReconcileService::toBatchVO);
    }

    /**
     * 分页查询当前租户对账差异明细。
     *
     * @param query 查询参数
     * @return 标准分页结果
     */
    public PageResult<PayReconcileDiffVO> pageDiffs(PayReconcileDiffPageQuery query) {
        Long tenantId = resolveEffectiveTenantId();
        PayReconcileDiffPageQuery safe = query != null ? query : new PayReconcileDiffPageQuery();
        long current = Math.max(1L, safe.getCurrent());
        long size = Math.min(100L, Math.max(1L, safe.getSize()));

        LambdaQueryWrapper<ExtPayReconcileDiff> wrapper = Wrappers.lambdaQuery();
        wrapper.eq(ExtPayReconcileDiff::getTenantId, tenantId);
        if (safe.getBatchId() != null) {
            wrapper.eq(ExtPayReconcileDiff::getBatchId, safe.getBatchId());
        }
        if (safe.getMerchantId() != null) {
            wrapper.eq(ExtPayReconcileDiff::getMerchantId, safe.getMerchantId());
        }
        eqIfHasText(wrapper, ExtPayReconcileDiff::getBillDate, safe.getBillDate());
        eqIfHasText(wrapper, ExtPayReconcileDiff::getDiffType, safe.getDiffType());
        eqIfHasText(wrapper, ExtPayReconcileDiff::getHandleStatus, safe.getHandleStatus());
        PayLogicalKeySupport.applyContainsLike(wrapper, ExtPayReconcileDiff::getPayOrderNo, safe.getPayOrderNo());
        PayLogicalKeySupport.applyContainsLike(wrapper, ExtPayReconcileDiff::getRefundNo, safe.getRefundNo());
        wrapper.orderByAsc(ExtPayReconcileDiff::getHandleStatus)
                .orderByDesc(ExtPayReconcileDiff::getId);

        Page<ExtPayReconcileDiff> page = diffMapper.selectPage(new Page<>(current, size), wrapper);
        if (CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(current, size);
        }
        return PayLogicalKeySupport.toPageResult(page, PayReconcileService::toDiffVO);
    }

    /**
     * 对 {@code STATUS_MISMATCH} 或 {@code REFUND_MISMATCH} 差异发起实时复核自动补账并置为 {@code AUTO_FIXED}。
     *
     * @param diffId 差异明细主键
     * @return 更新后的差异明细视图
     */
    public PayReconcileDiffVO syncFixDiff(Long diffId) {
        Long tenantId = resolveEffectiveTenantId();
        ExtPayReconcileDiff diff = requireDiff(tenantId, diffId);
        if (!HANDLE_PENDING.equals(diff.getHandleStatus())) {
            throw new BusinessException(ExtPayResultCode.PAY_RECONCILE_DIFF_ALREADY_HANDLED);
        }
        if (!DIFF_STATUS_MISMATCH.equals(diff.getDiffType()) && !DIFF_REFUND_MISMATCH.equals(diff.getDiffType())) {
            throw new BusinessException(ExtPayResultCode.PAY_ORDER_STATE_NOT_ALLOWED,
                    "仅状态不一致或退款差异支持实时复核自动补账，其他差异请人工核销");
        }

        ExtPayMerchant merchant = requireMerchantAllowDisabled(tenantId, diff.getMerchantId());
        PayChannelType channel = PayLogicalKeySupport.parseChannelTypeStrict(merchant.getChannelType());
        String remark;

        if (DIFF_STATUS_MISMATCH.equals(diff.getDiffType())) {
            if (!StringUtils.hasText(diff.getPayOrderNo())) {
                throw new BusinessException(ExtPayResultCode.PAY_ORDER_NOT_FOUND);
            }
            if (channel == PayChannelType.MOCK) {
                if (!isChannelSuccessState(diff.getChannelState())) {
                    throw new BusinessException(ExtPayResultCode.PAY_ORDER_STATE_NOT_ALLOWED,
                            "渠道账单并非支付成功终态，请人工核销");
                }
                PayTradeSettlementService.SettlementResult settled = settlementService.settlePaymentSuccess(
                        tenantId,
                        diff.getPayOrderNo(),
                        diff.getChannelAmount(),
                        diff.getChannelTradeNo(),
                        "reconcile_auto_fix",
                        LocalDateTime.now(clock)
                );
                if (settled.isFailed()) {
                    throw new BusinessException(ExtPayResultCode.PAY_ORDER_STATE_NOT_ALLOWED, settled.message());
                }
                remark = "MOCK 对账复核自动补账成功（推进至 SUCCESS）";
            } else {
                PayOrderDetailResult synced = payGatewayService.queryOrder(
                        new PayOrderQueryCommand(tenantId, diff.getPayOrderNo(), true));
                if (synced.status() != PayOrderState.SUCCESS) {
                    throw new BusinessException(ExtPayResultCode.PAY_ORDER_STATE_NOT_ALLOWED,
                            "实时向渠道复核后订单仍未支付成功（当前状态：" + synced.status() + "）");
                }
                remark = "渠道实时查单复核自动补账成功（SUCCESS）";
            }
        } else {
            if (!StringUtils.hasText(diff.getRefundNo())) {
                throw new BusinessException(ExtPayResultCode.PAY_REFUND_NOT_FOUND);
            }
            if (channel == PayChannelType.MOCK) {
                PayTradeSettlementService.SettlementResult settled = settlementService.settleRefundSuccess(
                        tenantId,
                        diff.getPayOrderNo(),
                        diff.getRefundNo(),
                        diff.getChannelAmount(),
                        diff.getChannelTradeNo(),
                        "MOCK模拟原路账户",
                        LocalDateTime.now(clock)
                );
                if (settled.isFailed()) {
                    throw new BusinessException(ExtPayResultCode.PAY_ORDER_STATE_NOT_ALLOWED, settled.message());
                }
                remark = "MOCK 退款对账复核自动补账成功";
            } else {
                PayRefundResult synced = payGatewayService.queryRefund(
                        new PayRefundQueryCommand(tenantId, diff.getRefundNo(), true));
                if (synced.status() != PayRefundState.SUCCESS) {
                    throw new BusinessException(ExtPayResultCode.PAY_ORDER_STATE_NOT_ALLOWED,
                            "实时向渠道复核后退款单仍未成功（当前状态：" + synced.status() + "）");
                }
                remark = "渠道实时查退复核自动补账成功（SUCCESS）";
            }
        }

        return markDiffResolvedTx(tenantId, diff, HANDLE_AUTO_FIXED, remark);
    }

    /**
     * 人工核销或忽略对账差异（强制备注，拒绝重复处置非 {@code PENDING} 差异）。
     *
     * @param diffId  差异明细主键
     * @param request 处置请求
     * @return 更新后的差异明细视图
     */
    public PayReconcileDiffVO handleDiff(Long diffId, PayReconcileDiffHandleRequest request) {
        String targetStatus = request.getHandleStatus().trim().toUpperCase(Locale.ROOT);
        if (!HANDLE_HANDLED.equals(targetStatus) && !HANDLE_IGNORED.equals(targetStatus)) {
            throw new BusinessException(ExtPayResultCode.PAY_ORDER_STATE_NOT_ALLOWED,
                    "人工处置状态仅允许 HANDLED 或 IGNORED");
        }
        String remark = PayLogicalKeySupport.trimToNull(request.getHandleRemark());
        if (remark == null) {
            throw new BusinessException(ExtPayResultCode.PAY_ORDER_STATE_NOT_ALLOWED, "人工核销备注不能为空");
        }
        Long tenantId = resolveEffectiveTenantId();
        ExtPayReconcileDiff diff = requireDiff(tenantId, diffId);
        if (!HANDLE_PENDING.equals(diff.getHandleStatus())) {
            throw new BusinessException(ExtPayResultCode.PAY_RECONCILE_DIFF_ALREADY_HANDLED);
        }
        return markDiffResolvedTx(tenantId, diff, targetStatus, remark);
    }

    private PayReconcileBatchVO triggerChannelDownloadInternal(
            Long tenantId,
            ExtPayMerchant merchant,
            PayChannelType channel,
            String billDate,
            String billType
    ) {
        PayTemplate payTemplate = payTemplateProvider != null ? payTemplateProvider.getIfAvailable() : null;
        if (payTemplate == null) {
            throw new BusinessException(ExtPayResultCode.PAY_CHANNEL_CALL_FAILED, "支付渠道模板尚未装配");
        }
        PayBillDownloadRequest downloadReq = new PayBillDownloadRequest();
        downloadReq.setChannel(channel == PayChannelType.WECHAT_PAY ? PayChannel.WECHAT_PAY : PayChannel.ALIPAY);
        downloadReq.setMerchantKey(PayLogicalKeySupport.buildLogicalKey(tenantId, merchant.getMerchantCode()));
        downloadReq.setBillDate(billDate);
        if (channel == PayChannelType.WECHAT_PAY) {
            downloadReq.setBillType(billType);
            downloadReq.setTarType("GZIP");
        } else {
            downloadReq.setBillType("trade");
        }

        LocalBillSnapshot local = loadLocalSnapshot(tenantId, merchant.getId(), billDate, billType);
        // 事务外下载渠道账单输入流（零 DB 连接持有）
        try (InputStream stream = payTemplate.downloadBillStream(downloadReq)) {
            if (stream == null) {
                throw new BusinessException(ExtPayResultCode.PAY_CHANNEL_CALL_FAILED, "渠道未返回有效对账单流");
            }
            return executeStreamingReconcile(
                    tenantId, merchant, billDate, billType, SOURCE_CHANNEL_DOWNLOAD, local, stream);
        } catch (IOException ex) {
            throw new BusinessException(ExtPayResultCode.PAY_CHANNEL_CALL_FAILED,
                    "读取渠道对账单流失败: " + ex.getMessage(), ex);
        } catch (PayException ex) {
            throw new BusinessException(ExtPayResultCode.PAY_CHANNEL_CALL_FAILED,
                    "下载渠道对账单失败: " + ex.getMessage(), ex);
        }
    }

    private PayReconcileBatchVO executeStreamingReconcile(
            Long tenantId,
            ExtPayMerchant merchant,
            String billDate,
            String billType,
            String sourceMode,
            LocalBillSnapshot local,
            InputStream stream
    ) {
        // 1. 短事务 1：保留既有批次历史，将旧最新批次翻为 0 并插入新 RUNNING 批次
        ExtPayReconcileBatch batch = txTemplate.execute(status -> {
            batchMapper.update(null, Wrappers.<ExtPayReconcileBatch>lambdaUpdate()
                    .eq(ExtPayReconcileBatch::getTenantId, tenantId)
                    .eq(ExtPayReconcileBatch::getMerchantId, merchant.getId())
                    .eq(ExtPayReconcileBatch::getBillDate, billDate)
                    .eq(ExtPayReconcileBatch::getBillType, billType)
                    .eq(ExtPayReconcileBatch::getIsLatest, 1)
                    .set(ExtPayReconcileBatch::getIsLatest, 0));

            ExtPayReconcileBatch created = new ExtPayReconcileBatch();
            created.setTenantId(tenantId);
            created.setBatchNo(nextBatchNo());
            created.setMerchantId(merchant.getId());
            created.setMerchantCode(merchant.getMerchantCode());
            created.setChannelType(merchant.getChannelType());
            created.setBillDate(billDate);
            created.setBillType(billType);
            created.setSourceMode(sourceMode);
            created.setIsLatest(1);
            created.setStatus(BATCH_RUNNING);
            created.setChannelTotalCount(0);
            created.setChannelTotalAmount(BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY));
            created.setChannelRefundAmount(BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY));
            created.setLocalTotalCount(local.paidOrders().size());
            created.setLocalTotalAmount(local.totalPaidAmount());
            created.setLocalRefundAmount(local.totalRefundAmount());
            created.setDiffCount(0);
            created.setUnresolvedDiffCount(0);
            batchMapper.insert(created);
            return created;
        });

        if (batch == null) {
            throw new BusinessException(ExtPayResultCode.PAY_RECONCILE_FILE_INVALID, "创建对账批次失败");
        }

        // 2. 事务外：交由底座 PayBillParser O(1) 流式逐行解析与内存差集比对
        ReconcileAccumulator acc = new ReconcileAccumulator(tenantId, batch.getId(), merchant.getId(), billDate, billType, local);
        PayBillParser parser = resolveBillParser();
        try {
            parser.parse(stream, null, entry -> consumeBillEntry(entry, acc));
            finalizeLocalOnlyDiffs(acc);
        } catch (Exception ex) {
            String safeError = truncateMessage(ex.getMessage());
            log.warn("对账单流式解析失败: batchNo={}, sourceMode={}, error={}",
                    batch.getBatchNo(), sourceMode, safeError);
            txTemplate.executeWithoutResult(status -> batchMapper.update(null,
                    Wrappers.<ExtPayReconcileBatch>lambdaUpdate()
                            .eq(ExtPayReconcileBatch::getId, batch.getId())
                            .eq(ExtPayReconcileBatch::getTenantId, tenantId)
                            .set(ExtPayReconcileBatch::getStatus, BATCH_FAILED)
                            .set(ExtPayReconcileBatch::getErrorMessage, safeError)
                            .set(ExtPayReconcileBatch::getFinishTime, LocalDateTime.now(clock))));
            if (SOURCE_MANUAL_UPLOAD.equals(sourceMode)) {
                throw new BusinessException(ExtPayResultCode.PAY_RECONCILE_FILE_INVALID,
                        "对账单解析失败: " + safeError, ex);
            }
            throw new BusinessException(ExtPayResultCode.PAY_CHANNEL_CALL_FAILED,
                    "渠道对账单解析失败: " + safeError, ex);
        }

        // 3. 短事务 2：落盘全部差异明细并完结批次统计
        LocalDateTime finishTime = LocalDateTime.now(clock);
        txTemplate.executeWithoutResult(status -> {
            for (ExtPayReconcileDiff diff : acc.diffs) {
                diffMapper.insert(diff);
            }
            int diffCount = acc.diffs.size();
            batchMapper.update(null, Wrappers.<ExtPayReconcileBatch>lambdaUpdate()
                    .eq(ExtPayReconcileBatch::getId, batch.getId())
                    .eq(ExtPayReconcileBatch::getTenantId, tenantId)
                    .set(ExtPayReconcileBatch::getStatus, diffCount == 0 ? BATCH_MATCHED : BATCH_HAS_DIFF)
                    .set(ExtPayReconcileBatch::getChannelTotalCount, acc.channelTotalCount)
                    .set(ExtPayReconcileBatch::getChannelTotalAmount, acc.channelTotalAmount.setScale(2, RoundingMode.HALF_UP))
                    .set(ExtPayReconcileBatch::getChannelRefundAmount, acc.channelRefundAmount.setScale(2, RoundingMode.HALF_UP))
                    .set(ExtPayReconcileBatch::getDiffCount, diffCount)
                    .set(ExtPayReconcileBatch::getUnresolvedDiffCount, diffCount)
                    .set(ExtPayReconcileBatch::getFinishTime, finishTime));
        });

        ExtPayReconcileBatch finished = batchMapper.selectById(batch.getId());
        return toBatchVO(finished != null ? finished : batch);
    }

    private void consumeBillEntry(PayBillEntry entry, ReconcileAccumulator acc) {
        if (entry == null) {
            return;
        }
        boolean isRefundLine = isRefundEntry(entry);
        if (isRefundLine) {
            if ("SUCCESS".equalsIgnoreCase(acc.billType)) {
                return;
            }
            BigDecimal chRefund = safeMoney(entry.getRefundAmount()).abs();
            acc.channelRefundAmount = acc.channelRefundAmount.add(chRefund);
            String refundNo = PayLogicalKeySupport.trimToNull(entry.getOutRefundNo());
            ExtPayRefund localRefund = refundNo != null ? acc.refundByNo.get(refundNo) : null;
            if (localRefund != null) {
                acc.matchedRefundNos.add(refundNo);
                if (localRefund.getRefundAmount().compareTo(chRefund) != 0) {
                    acc.addDiff(DIFF_REFUND_MISMATCH, localRefund.getPayOrderNo(), refundNo,
                            entry.getRefundId(), chRefund, localRefund.getRefundAmount(),
                            entry.getTradeState(), localRefund.getStatus(), entry);
                }
                return;
            }
            // 未命中当日成功退款单：进一步查全库是否存在同 refundNo 的 PENDING/FAILED 或跨日退款
            ExtPayRefund anyLocal = refundNo != null ? findRefundByNo(acc.tenantId, refundNo) : null;
            if (anyLocal != null && PayRefundState.SUCCESS.name().equals(anyLocal.getStatus())
                    && anyLocal.getRefundAmount().compareTo(chRefund) == 0) {
                return;
            }
            acc.addDiff(DIFF_REFUND_MISMATCH,
                    anyLocal != null ? anyLocal.getPayOrderNo() : entry.getOutTradeNo(),
                    refundNo,
                    entry.getRefundId(),
                    chRefund,
                    anyLocal != null ? anyLocal.getRefundAmount() : null,
                    entry.getTradeState(),
                    anyLocal != null ? anyLocal.getStatus() : "MISSING",
                    entry);
            return;
        }

        if ("REFUND".equalsIgnoreCase(acc.billType)) {
            return;
        }
        acc.channelTotalCount++;
        BigDecimal chAmount = safeMoney(entry.getTotalAmount()).abs();
        acc.channelTotalAmount = acc.channelTotalAmount.add(chAmount);
        String outTradeNo = PayLogicalKeySupport.trimToNull(entry.getOutTradeNo());
        ExtPayOrder localOrder = outTradeNo != null ? acc.orderByNo.get(outTradeNo) : null;
        if (localOrder != null) {
            acc.matchedOrderNos.add(outTradeNo);
            BigDecimal localAmt = safeMoney(localOrder.getPaidAmount());
            if (localAmt.compareTo(chAmount) != 0) {
                acc.addDiff(DIFF_AMOUNT_MISMATCH, outTradeNo, null,
                        entry.getTransactionId(), chAmount, localAmt,
                        entry.getTradeState(), localOrder.getStatus(), entry);
            }
            return;
        }

        // 当日成功单未命中：查全库区分 STATUS_MISMATCH / 跨零点正常单 / CHANNEL_ONLY
        ExtPayOrder anyLocal = outTradeNo != null ? findOrderByNo(acc.tenantId, outTradeNo) : null;
        if (anyLocal == null) {
            acc.addDiff(DIFF_CHANNEL_ONLY, outTradeNo, null,
                    entry.getTransactionId(), chAmount, null,
                    entry.getTradeState(), "MISSING", entry);
        } else if (!PayOrderState.SUCCESS.name().equals(anyLocal.getStatus())) {
            acc.addDiff(DIFF_STATUS_MISMATCH, outTradeNo, null,
                    entry.getTransactionId(), chAmount, anyLocal.getTotalAmount(),
                    entry.getTradeState(), anyLocal.getStatus(), entry);
        } else if (safeMoney(anyLocal.getPaidAmount()).compareTo(chAmount) != 0) {
            acc.addDiff(DIFF_AMOUNT_MISMATCH, outTradeNo, null,
                    entry.getTransactionId(), chAmount, anyLocal.getPaidAmount(),
                    entry.getTradeState(), anyLocal.getStatus(), entry);
        }
    }

    private void finalizeLocalOnlyDiffs(ReconcileAccumulator acc) {
        if (!"REFUND".equalsIgnoreCase(acc.billType)) {
            for (ExtPayOrder order : acc.local.paidOrders()) {
                if (!acc.matchedOrderNos.contains(order.getPayOrderNo())) {
                    acc.addDiff(DIFF_LOCAL_ONLY, order.getPayOrderNo(), null,
                            order.getChannelTradeNo(), null, order.getPaidAmount(),
                            "MISSING", order.getStatus(), null);
                }
            }
        }
        if (!"SUCCESS".equalsIgnoreCase(acc.billType)) {
            for (ExtPayRefund refund : acc.local.successRefunds()) {
                if (!acc.matchedRefundNos.contains(refund.getRefundNo())) {
                    acc.addDiff(DIFF_REFUND_MISMATCH, refund.getPayOrderNo(), refund.getRefundNo(),
                            refund.getChannelRefundNo(), null, refund.getRefundAmount(),
                            "MISSING", refund.getStatus(), null);
                }
            }
        }
    }

    private PayReconcileDiffVO markDiffResolvedTx(
            Long tenantId,
            ExtPayReconcileDiff diff,
            String targetStatus,
            String remark
    ) {
        String operator = resolveOperator();
        LocalDateTime now = LocalDateTime.now(clock);
        txTemplate.executeWithoutResult(status -> {
            int updated = diffMapper.update(null, Wrappers.<ExtPayReconcileDiff>lambdaUpdate()
                    .eq(ExtPayReconcileDiff::getId, diff.getId())
                    .eq(ExtPayReconcileDiff::getTenantId, tenantId)
                    .eq(ExtPayReconcileDiff::getHandleStatus, HANDLE_PENDING)
                    .set(ExtPayReconcileDiff::getHandleStatus, targetStatus)
                    .set(ExtPayReconcileDiff::getHandleRemark, remark)
                    .set(ExtPayReconcileDiff::getHandledBy, operator)
                    .set(ExtPayReconcileDiff::getHandledTime, now));
            if (updated == 0) {
                throw new BusinessException(ExtPayResultCode.PAY_RECONCILE_DIFF_ALREADY_HANDLED);
            }
            Long unresolved = diffMapper.selectCount(Wrappers.<ExtPayReconcileDiff>lambdaQuery()
                    .eq(ExtPayReconcileDiff::getTenantId, tenantId)
                    .eq(ExtPayReconcileDiff::getBatchId, diff.getBatchId())
                    .eq(ExtPayReconcileDiff::getHandleStatus, HANDLE_PENDING));
            batchMapper.update(null, Wrappers.<ExtPayReconcileBatch>lambdaUpdate()
                    .eq(ExtPayReconcileBatch::getId, diff.getBatchId())
                    .eq(ExtPayReconcileBatch::getTenantId, tenantId)
                    .set(ExtPayReconcileBatch::getUnresolvedDiffCount, unresolved != null ? unresolved.intValue() : 0));
        });
        return toDiffVO(requireDiff(tenantId, diff.getId()));
    }

    private LocalBillSnapshot loadLocalSnapshot(Long tenantId, Long merchantId, String billDate, String billType) {
        LocalDate date = LocalDate.parse(billDate);
        LocalDateTime start = date.atStartOfDay();
        LocalDateTime end = date.plusDays(1).atStartOfDay();

        List<ExtPayOrder> paidOrders = "REFUND".equalsIgnoreCase(billType)
                ? Collections.emptyList()
                : orderMapper.selectList(Wrappers.<ExtPayOrder>lambdaQuery()
                        .eq(ExtPayOrder::getTenantId, tenantId)
                        .eq(ExtPayOrder::getMerchantId, merchantId)
                        .eq(ExtPayOrder::getStatus, PayOrderState.SUCCESS.name())
                        .ge(ExtPayOrder::getPayTime, start)
                        .lt(ExtPayOrder::getPayTime, end));

        List<ExtPayRefund> successRefunds = "SUCCESS".equalsIgnoreCase(billType)
                ? Collections.emptyList()
                : refundMapper.selectList(Wrappers.<ExtPayRefund>lambdaQuery()
                        .eq(ExtPayRefund::getTenantId, tenantId)
                        .eq(ExtPayRefund::getMerchantId, merchantId)
                        .eq(ExtPayRefund::getStatus, PayRefundState.SUCCESS.name())
                        .ge(ExtPayRefund::getRefundTime, start)
                        .lt(ExtPayRefund::getRefundTime, end));

        BigDecimal totalPaid = paidOrders.stream()
                .map(o -> safeMoney(o.getPaidAmount()))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal totalRefund = successRefunds.stream()
                .map(r -> safeMoney(r.getRefundAmount()))
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        return new LocalBillSnapshot(paidOrders, successRefunds, totalPaid, totalRefund);
    }

    private List<ExtPayOrder> loadNonSuccessOrdersForDay(Long tenantId, Long merchantId, String billDate) {
        LocalDate date = LocalDate.parse(billDate);
        LocalDateTime start = date.atStartOfDay();
        LocalDateTime end = date.plusDays(1).atStartOfDay();
        return orderMapper.selectList(Wrappers.<ExtPayOrder>lambdaQuery()
                .eq(ExtPayOrder::getTenantId, tenantId)
                .eq(ExtPayOrder::getMerchantId, merchantId)
                .ne(ExtPayOrder::getStatus, PayOrderState.SUCCESS.name())
                .ge(ExtPayOrder::getCreateTime, start)
                .lt(ExtPayOrder::getCreateTime, end)
                .orderByAsc(ExtPayOrder::getId));
    }

    private ExtPayMerchant requireMerchantAllowDisabled(Long tenantId, Long merchantId) {
        if (merchantId == null) {
            throw new BusinessException(ExtPayResultCode.PAY_MERCHANT_NOT_FOUND);
        }
        ExtPayMerchant merchant = merchantMapper.selectOne(Wrappers.<ExtPayMerchant>lambdaQuery()
                .eq(ExtPayMerchant::getTenantId, tenantId)
                .eq(ExtPayMerchant::getId, merchantId)
                .last("LIMIT 1"));
        if (merchant == null) {
            throw new BusinessException(ExtPayResultCode.PAY_MERCHANT_NOT_FOUND);
        }
        return merchant;
    }

    private ExtPayReconcileDiff requireDiff(Long tenantId, Long diffId) {
        if (diffId == null) {
            throw new BusinessException(ExtPayResultCode.PAY_RECONCILE_BATCH_NOT_FOUND);
        }
        ExtPayReconcileDiff diff = diffMapper.selectOne(Wrappers.<ExtPayReconcileDiff>lambdaQuery()
                .eq(ExtPayReconcileDiff::getTenantId, tenantId)
                .eq(ExtPayReconcileDiff::getId, diffId)
                .last("LIMIT 1"));
        if (diff == null) {
            throw new BusinessException(ExtPayResultCode.PAY_RECONCILE_BATCH_NOT_FOUND);
        }
        return diff;
    }

    private ExtPayOrder findOrderByNo(Long tenantId, String payOrderNo) {
        return orderMapper.selectOne(Wrappers.<ExtPayOrder>lambdaQuery()
                .eq(ExtPayOrder::getTenantId, tenantId)
                .eq(ExtPayOrder::getPayOrderNo, payOrderNo)
                .last("LIMIT 1"));
    }

    private ExtPayRefund findRefundByNo(Long tenantId, String refundNo) {
        return refundMapper.selectOne(Wrappers.<ExtPayRefund>lambdaQuery()
                .eq(ExtPayRefund::getTenantId, tenantId)
                .eq(ExtPayRefund::getRefundNo, refundNo)
                .last("LIMIT 1"));
    }

    private void validateUploadFile(String originalFilename, long fileSizeBytes, InputStream inputStream) {
        if (inputStream == null || fileSizeBytes <= 0L) {
            throw new BusinessException(ExtPayResultCode.PAY_RECONCILE_FILE_INVALID, "对账单文件不能为空");
        }
        if (fileSizeBytes > properties.getMaxReconcileUploadBytes()) {
            throw new BusinessException(ExtPayResultCode.PAY_RECONCILE_FILE_INVALID, "对账单文件超出大小上限（20MB）");
        }
        String name = originalFilename != null ? originalFilename.trim().toLowerCase(Locale.ROOT) : "";
        int dot = name.lastIndexOf('.');
        String ext = dot >= 0 ? name.substring(dot) : "";
        if (!ALLOWED_UPLOAD_EXT.contains(ext)) {
            throw new BusinessException(ExtPayResultCode.PAY_RECONCILE_FILE_INVALID,
                    "仅支持上传 .csv / .zip / .gz / .gzip 对账单文件");
        }
    }

    private static String validateBillDate(String raw) {
        String trimmed = PayLogicalKeySupport.trimToNull(raw);
        if (trimmed == null) {
            throw new BusinessException(ExtPayResultCode.PAY_RECONCILE_FILE_INVALID, "对账日期不能为空");
        }
        try {
            return LocalDate.parse(trimmed).toString();
        } catch (DateTimeParseException ex) {
            throw new BusinessException(ExtPayResultCode.PAY_RECONCILE_FILE_INVALID,
                    "对账日期格式须为 yyyy-MM-dd", ex);
        }
    }

    private static String normalizeBillType(String raw) {
        String trimmed = PayLogicalKeySupport.trimToNull(raw);
        if (trimmed == null) {
            return "ALL";
        }
        String upper = trimmed.toUpperCase(Locale.ROOT);
        if (!ALLOWED_BILL_TYPES.contains(upper)) {
            throw new BusinessException(ExtPayResultCode.PAY_RECONCILE_FILE_INVALID,
                    "账单类型仅允许 ALL / SUCCESS / REFUND");
        }
        return upper;
    }

    private static boolean isRefundEntry(PayBillEntry entry) {
        if (StringUtils.hasText(entry.getOutRefundNo())) {
            return true;
        }
        String state = entry.getTradeState() != null ? entry.getTradeState().toUpperCase(Locale.ROOT) : "";
        String type = entry.getTradeType() != null ? entry.getTradeType() : "";
        return state.contains("REFUND") || state.contains("退款") || type.contains("退款");
    }

    private static boolean isChannelSuccessState(String rawState) {
        if (!StringUtils.hasText(rawState)) {
            return true;
        }
        String upper = rawState.trim().toUpperCase(Locale.ROOT);
        return "SUCCESS".equals(upper) || upper.contains("成功") || "TRADE_SUCCESS".equals(upper)
                || "TRADE_FINISHED".equals(upper);
    }

    private PayBillParser resolveBillParser() {
        PayBillParser parser = billParserProvider != null ? billParserProvider.getIfAvailable() : null;
        return parser != null ? parser : new PayBillParser();
    }

    private String nextBatchNo() {
        String ts = LocalDateTime.now(clock).format(BATCH_TIME_FMT);
        StringBuilder sb = new StringBuilder(28);
        sb.append("REC").append(ts);
        for (int i = 0; i < 13; i++) {
            sb.append(ALPHANUM[SECURE_RANDOM.nextInt(ALPHANUM.length)]);
        }
        return sb.toString();
    }

    private Long resolveEffectiveTenantId() {
        SolidTenantProperties tenantProps = tenantPropertiesProvider != null
                ? tenantPropertiesProvider.getIfAvailable()
                : null;
        if (tenantProps == null || !tenantProps.isEnabled()) {
            return SolidConstants.PLATFORM_TENANT_ID;
        }
        Long current = TenantContextHolder.getTenantIdAsLong();
        return current != null ? current : SolidConstants.PLATFORM_TENANT_ID;
    }

    private static String resolveOperator() {
        String uid = UserContextHolder.getUserId();
        return StringUtils.hasText(uid) ? uid : "SYSTEM";
    }

    private static BigDecimal safeMoney(BigDecimal val) {
        return val != null ? val.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);
    }

    private static String truncateMessage(String raw) {
        if (!StringUtils.hasText(raw)) {
            return "未知解析错误";
        }
        String trimmed = raw.trim();
        return trimmed.length() <= 480 ? trimmed : trimmed.substring(0, 480);
    }

    private static <T> void eqIfHasText(
            LambdaQueryWrapper<T> wrapper,
            SFunction<T, String> column,
            String value
    ) {
        String trimmed = PayLogicalKeySupport.trimToNull(value);
        if (trimmed != null) {
            wrapper.eq(column, trimmed);
        }
    }

    private static PayReconcileBatchVO toBatchVO(ExtPayReconcileBatch batch) {
        return PayReconcileBatchVO.builder()
                .id(batch.getId())
                .batchNo(batch.getBatchNo())
                .merchantId(batch.getMerchantId())
                .merchantCode(batch.getMerchantCode())
                .channelType(batch.getChannelType())
                .billDate(batch.getBillDate())
                .billType(batch.getBillType())
                .sourceMode(batch.getSourceMode())
                .latest(Integer.valueOf(1).equals(batch.getIsLatest()))
                .status(batch.getStatus())
                .channelTotalCount(batch.getChannelTotalCount())
                .channelTotalAmount(batch.getChannelTotalAmount())
                .channelRefundAmount(batch.getChannelRefundAmount())
                .localTotalCount(batch.getLocalTotalCount())
                .localTotalAmount(batch.getLocalTotalAmount())
                .localRefundAmount(batch.getLocalRefundAmount())
                .diffCount(batch.getDiffCount())
                .unresolvedDiffCount(batch.getUnresolvedDiffCount())
                .errorMessage(batch.getErrorMessage())
                .createBy(batch.getCreateBy())
                .createTime(batch.getCreateTime())
                .finishTime(batch.getFinishTime())
                .build();
    }

    private static PayReconcileDiffVO toDiffVO(ExtPayReconcileDiff diff) {
        boolean syncFixable = HANDLE_PENDING.equals(diff.getHandleStatus())
                && (DIFF_STATUS_MISMATCH.equals(diff.getDiffType()) || DIFF_REFUND_MISMATCH.equals(diff.getDiffType()));
        return PayReconcileDiffVO.builder()
                .id(diff.getId())
                .batchId(diff.getBatchId())
                .merchantId(diff.getMerchantId())
                .billDate(diff.getBillDate())
                .diffType(diff.getDiffType())
                .payOrderNo(diff.getPayOrderNo())
                .refundNo(diff.getRefundNo())
                .channelTradeNo(diff.getChannelTradeNo())
                .channelAmount(diff.getChannelAmount())
                .localAmount(diff.getLocalAmount())
                .channelState(diff.getChannelState())
                .localState(diff.getLocalState())
                .rawLineJson(diff.getRawLineJson())
                .handleStatus(diff.getHandleStatus())
                .handleRemark(diff.getHandleRemark())
                .handledBy(diff.getHandledBy())
                .handledTime(diff.getHandledTime())
                .syncFixable(syncFixable)
                .createTime(diff.getCreateTime())
                .build();
    }

    private record LocalBillSnapshot(
            List<ExtPayOrder> paidOrders,
            List<ExtPayRefund> successRefunds,
            BigDecimal totalPaidAmount,
            BigDecimal totalRefundAmount
    ) {
    }

    private static final class ReconcileAccumulator {
        final Long tenantId;
        final Long batchId;
        final Long merchantId;
        final String billDate;
        final String billType;
        final LocalBillSnapshot local;
        final Map<String, ExtPayOrder> orderByNo = new HashMap<>();
        final Map<String, ExtPayRefund> refundByNo = new HashMap<>();
        final Set<String> matchedOrderNos = new HashSet<>();
        final Set<String> matchedRefundNos = new HashSet<>();
        final List<ExtPayReconcileDiff> diffs = new ArrayList<>();
        int channelTotalCount;
        BigDecimal channelTotalAmount = BigDecimal.ZERO;
        BigDecimal channelRefundAmount = BigDecimal.ZERO;

        ReconcileAccumulator(
                Long tenantId,
                Long batchId,
                Long merchantId,
                String billDate,
                String billType,
                LocalBillSnapshot local
        ) {
            this.tenantId = tenantId;
            this.batchId = batchId;
            this.merchantId = merchantId;
            this.billDate = billDate;
            this.billType = billType;
            this.local = local;
            for (ExtPayOrder order : local.paidOrders()) {
                orderByNo.put(order.getPayOrderNo(), order);
            }
            for (ExtPayRefund refund : local.successRefunds()) {
                refundByNo.put(refund.getRefundNo(), refund);
            }
        }

        void addDiff(
                String diffType,
                String payOrderNo,
                String refundNo,
                String channelTradeNo,
                BigDecimal channelAmount,
                BigDecimal localAmount,
                String channelState,
                String localState,
                PayBillEntry rawEntry
        ) {
            ExtPayReconcileDiff diff = new ExtPayReconcileDiff();
            diff.setTenantId(tenantId);
            diff.setBatchId(batchId);
            diff.setMerchantId(merchantId);
            diff.setBillDate(billDate);
            diff.setDiffType(diffType);
            diff.setPayOrderNo(payOrderNo);
            diff.setRefundNo(refundNo);
            diff.setChannelTradeNo(channelTradeNo);
            diff.setChannelAmount(channelAmount);
            diff.setLocalAmount(localAmount);
            diff.setChannelState(channelState);
            diff.setLocalState(localState);
            diff.setRawLineJson(serializeRawLine(rawEntry));
            diff.setHandleStatus(HANDLE_PENDING);
            diffs.add(diff);
        }

        private static String serializeRawLine(PayBillEntry entry) {
            if (entry == null) {
                return null;
            }
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("tradeTime", entry.getTradeTime());
            summary.put("outTradeNo", entry.getOutTradeNo());
            summary.put("transactionId", entry.getTransactionId());
            summary.put("outRefundNo", entry.getOutRefundNo());
            summary.put("refundId", entry.getRefundId());
            summary.put("tradeState", entry.getTradeState());
            summary.put("totalAmount", entry.getTotalAmount());
            summary.put("refundAmount", entry.getRefundAmount());
            return PayNoGenerator.truncateUtf8(JsonUtil.toJsonString(summary), 4000);
        }
    }
}
