package io.github.atengk.solid.ext.pay.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.core.util.JsonUtil;
import io.github.atengk.boot.pay.core.callback.PayCallbackHandler;
import io.github.atengk.boot.pay.model.callback.PayCallbackResponse;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.properties.SolidTenantProperties;
import io.github.atengk.solid.common.spi.pay.PayChannelType;
import io.github.atengk.solid.common.spi.pay.PayOrderState;
import io.github.atengk.solid.ext.pay.entity.ExtPayMerchant;
import io.github.atengk.solid.ext.pay.entity.ExtPayNotifyLog;
import io.github.atengk.solid.ext.pay.enums.ExtPayResultCode;
import io.github.atengk.solid.ext.pay.mapper.ExtPayMerchantMapper;
import io.github.atengk.solid.ext.pay.mapper.ExtPayNotifyLogMapper;
import io.github.atengk.solid.ext.pay.model.MockNotifyPayload;
import io.github.atengk.solid.ext.pay.model.PayMerchantSecretConfig;
import io.github.atengk.solid.ext.pay.model.PayNotifyInboundRequest;
import io.github.atengk.solid.ext.pay.properties.SolidExtPayProperties;
import io.github.atengk.solid.ext.pay.request.PayNotifyLogPageQuery;
import io.github.atengk.solid.ext.pay.support.ExtPayMerchantCacheCoordinator;
import io.github.atengk.solid.ext.pay.support.MockPayChannelExecutor;
import io.github.atengk.solid.ext.pay.support.PayLogicalKeySupport;
import io.github.atengk.solid.ext.pay.support.PayMerchantCodec;
import io.github.atengk.solid.ext.pay.support.PayNoGenerator;
import io.github.atengk.solid.ext.pay.support.PayNotifyExecutionContext;
import io.github.atengk.solid.ext.pay.vo.PayNotifyLogDetailVO;
import io.github.atengk.solid.ext.pay.vo.PayNotifyLogPageItemVO;
import io.github.atengk.solid.system.api.service.RemoteTenantService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 防伪单入口异步回调处理、{@code MOCK} HMAC-SHA256 验签、通知日志审计与受控人工重放服务（零 Servlet 依赖）。
 *
 * @author Ateng
 * @since 2026-12-17
 */
@Slf4j
@RequiredArgsConstructor
public class PayNotifyService {

    /**
     * 回调日志原始请求体最大落库快照字节数（16KB）
     */
    public static final int MAX_LOG_BODY_BYTES = 16 * 1024;

    public static final String VERIFY_VERIFIED = "VERIFIED";
    public static final String VERIFY_FAILED = "VERIFY_FAILED";
    public static final String VERIFY_REJECTED = "REJECTED";

    public static final String PROCESS_PROCESSED = "PROCESSED";
    public static final String PROCESS_IGNORED_DUPLICATE = "IGNORED_DUPLICATE";
    public static final String PROCESS_FAILED = "FAILED";

    private static final String EVENT_UNKNOWN = "UNKNOWN";
    private static final String HEADER_MOCK_TIMESTAMP = "X-Mock-Pay-Timestamp";
    private static final String HEADER_MOCK_SIGNATURE = "X-Mock-Pay-Signature";
    private static final String JSON_UTF8 = "application/json;charset=utf-8";
    private static final String TEXT_UTF8 = "text/plain;charset=utf-8";

    private final ExtPayMerchantMapper merchantMapper;
    private final ExtPayNotifyLogMapper notifyLogMapper;
    private final PayMerchantCodec merchantCodec;
    private final MockPayChannelExecutor mockExecutor;
    private final PayTradeSettlementService settlementService;
    private final ExtPayMerchantCacheCoordinator cacheCoordinator;
    private final SolidExtPayProperties properties;
    private final Environment environment;
    private final ObjectProvider<PayCallbackHandler> callbackHandlerProvider;
    private final ObjectProvider<RemoteTenantService> remoteTenantServiceProvider;
    private final ObjectProvider<SolidTenantProperties> tenantPropertiesProvider;
    private final Clock clock;

    /**
     * 处理公开防伪单入口异步回调，返回渠道原生应答实体（严禁包装 {@code Result<T>}）。
     *
     * @param inbound 已与 Servlet 解耦的入站回调请求
     * @return 原生 HTTP 应答实体
     */
    public ResponseEntity<String> handleInboundNotify(PayNotifyInboundRequest inbound) {
        long startNanos = System.nanoTime();
        String rawChannel = inbound.channelSegment() != null ? inbound.channelSegment().trim() : "";
        PayChannelType expectedChannel = parsePathChannel(rawChannel);
        String maskedToken = maskTokenOrPlaceholder(inbound.notifyToken());
        String headersJson = serializeHeaders(inbound.whitelistHeaders());
        String truncatedBody = PayNoGenerator.truncateUtf8(inbound.rawBody(), MAX_LOG_BODY_BYTES);

        // 1. 渠道路径合法性校验（仅允许 wechat / alipay / mock）
        if (expectedChannel == null) {
            ResponseEntity<String> resp = buildJsonResponse(HttpStatus.BAD_REQUEST, "FAIL", "通知请求无效");
            persistLog(SolidConstants.PLATFORM_TENANT_ID, null, null,
                    rawChannel.isEmpty() ? "UNKNOWN" : rawChannel.toUpperCase(Locale.ROOT),
                    maskedToken, EVENT_UNKNOWN, null, null, null,
                    VERIFY_REJECTED, PROCESS_FAILED, resp, inbound.clientIp(),
                    headersJson, truncatedBody, "不支持的回调渠道路径", elapsedMs(startNanos));
            return resp;
        }

        // 2. 硬限入站请求体大小（默认 256KB）
        if (inbound.bodySizeBytes() > properties.getMaxNotifyBodyBytes()) {
            ResponseEntity<String> resp = expectedChannel == PayChannelType.ALIPAY
                    ? buildTextResponse(HttpStatus.PAYLOAD_TOO_LARGE, "fail")
                    : buildJsonResponse(HttpStatus.PAYLOAD_TOO_LARGE, "FAIL", "回调报文超出大小限制");
            persistLog(SolidConstants.PLATFORM_TENANT_ID, null, null, expectedChannel.name(),
                    maskedToken, EVENT_UNKNOWN, null, null, null,
                    VERIFY_REJECTED, PROCESS_FAILED, resp, inbound.clientIp(),
                    headersJson, truncatedBody, "入站回调报文超出大小上限", elapsedMs(startNanos));
            return resp;
        }

        // 3. 无租户过滤查找防伪令牌（未知/软删/通道不匹配/租户停用一律返回通用失败体，零泄露租户存在性）
        String token = PayLogicalKeySupport.trimToNull(inbound.notifyToken());
        ExtPayMerchant merchant = token != null ? findMerchantByNotifyToken(token) : null;
        if (merchant == null || !expectedChannel.name().equals(merchant.getChannelType())) {
            return rejectInvalidToken(expectedChannel, maskedToken, inbound, headersJson, truncatedBody, startNanos);
        }
        Long tenantId = merchant.getTenantId() != null ? merchant.getTenantId() : SolidConstants.PLATFORM_TENANT_ID;
        if (tenantId > SolidConstants.PLATFORM_TENANT_ID && !isTenantAvailable(tenantId)) {
            return rejectInvalidToken(expectedChannel, maskedToken, inbound, headersJson, truncatedBody, startNanos);
        }

        // 仅商户停用（status=1）时仍放行至验签流程，保障在途订单结算闭环
        String logicalKey = PayLogicalKeySupport.buildLogicalKey(tenantId, merchant.getMerchantCode());
        cacheCoordinator.putNotifyTokenRoute(token, logicalKey);

        return TenantContextHolder.runWithTenant(tenantId, () -> {
            if (expectedChannel == PayChannelType.MOCK) {
                return handleMockNotify(merchant, tenantId, maskedToken, inbound, headersJson, truncatedBody, startNanos);
            }
            return handleOfficialNotify(expectedChannel, merchant, tenantId, logicalKey,
                    maskedToken, inbound, headersJson, truncatedBody, startNanos);
        });
    }

    /**
     * 分页查询当前租户异步回调通知日志（只读）。
     *
     * @param query 查询参数
     * @return 标准分页结果
     */
    public PageResult<PayNotifyLogPageItemVO> pageNotifyLogs(PayNotifyLogPageQuery query) {
        Long tenantId = resolveEffectiveTenantId();
        PayNotifyLogPageQuery safeQuery = query != null ? query : new PayNotifyLogPageQuery();
        long current = Math.max(1L, safeQuery.getCurrent());
        long size = Math.min(100L, Math.max(1L, safeQuery.getSize()));

        LambdaQueryWrapper<ExtPayNotifyLog> wrapper = Wrappers.lambdaQuery();
        wrapper.eq(ExtPayNotifyLog::getTenantId, tenantId);
        PayLogicalKeySupport.applyContainsLike(wrapper, ExtPayNotifyLog::getPayOrderNo, safeQuery.getPayOrderNo());
        PayLogicalKeySupport.applyContainsLike(wrapper, ExtPayNotifyLog::getRefundNo, safeQuery.getRefundNo());
        if (safeQuery.getMerchantId() != null) {
            wrapper.eq(ExtPayNotifyLog::getMerchantId, safeQuery.getMerchantId());
        }
        eqIfHasText(wrapper, ExtPayNotifyLog::getChannelType, safeQuery.getChannelType());
        eqIfHasText(wrapper, ExtPayNotifyLog::getNotifyEventType, safeQuery.getNotifyEventType());
        eqIfHasText(wrapper, ExtPayNotifyLog::getVerifyStatus, safeQuery.getVerifyStatus());
        eqIfHasText(wrapper, ExtPayNotifyLog::getProcessStatus, safeQuery.getProcessStatus());
        if (safeQuery.getCreateTimeStart() != null) {
            wrapper.ge(ExtPayNotifyLog::getCreateTime, safeQuery.getCreateTimeStart());
        }
        if (safeQuery.getCreateTimeEnd() != null) {
            wrapper.le(ExtPayNotifyLog::getCreateTime, safeQuery.getCreateTimeEnd());
        }
        wrapper.orderByDesc(ExtPayNotifyLog::getCreateTime).orderByDesc(ExtPayNotifyLog::getId);

        Page<ExtPayNotifyLog> page = notifyLogMapper.selectPage(new Page<>(current, size), wrapper);
        if (CollectionUtils.isEmpty(page.getRecords())) {
            return PageResult.empty(current, size);
        }
        return PayLogicalKeySupport.toPageResult(page, PayNotifyService::toPageItemVO);
    }

    /**
     * 查询当前租户指定通知日志详情。
     *
     * @param id 通知日志主键
     * @return 日志详情视图
     */
    public PayNotifyLogDetailVO getNotifyLogDetail(Long id) {
        ExtPayNotifyLog entity = requireNotifyLog(id);
        return toDetailVO(entity);
    }

    /**
     * 受控人工重放：严格仅允许 {@code verify_status == VERIFIED && process_status == FAILED} 的记录。
     *
     * @param id 通知日志主键
     * @return 重放更新后的通知日志详情
     */
    public PayNotifyLogDetailVO replayNotifyLog(Long id) {
        ExtPayNotifyLog entity = requireNotifyLog(id);
        if (!VERIFY_VERIFIED.equals(entity.getVerifyStatus()) || !PROCESS_FAILED.equals(entity.getProcessStatus())) {
            throw new BusinessException(ExtPayResultCode.PAY_NOTIFY_REPLAY_NOT_ALLOWED);
        }

        Long tenantId = entity.getTenantId();
        PayChannelType channelType = PayLogicalKeySupport.parseChannelTypeStrict(entity.getChannelType());
        String newProcessStatus;
        String newError = null;
        String payOrderNo = entity.getPayOrderNo();
        String refundNo = entity.getRefundNo();
        String channelTradeNo = entity.getChannelTradeNo();

        try {
            if (channelType == PayChannelType.MOCK) {
                MockNotifyPayload payload = JsonUtil.parseObject(entity.getRequestBody(), MockNotifyPayload.class);
                PayTradeSettlementService.SettlementResult settled = dispatchMockPayload(tenantId, payload);
                newProcessStatus = settled.outcome().name();
                if (settled.isFailed()) {
                    newError = settled.message();
                }
                if (StringUtils.hasText(settled.payOrderNo())) {
                    payOrderNo = settled.payOrderNo();
                }
                if (StringUtils.hasText(settled.refundNo())) {
                    refundNo = settled.refundNo();
                }
                if (StringUtils.hasText(settled.channelTradeNo())) {
                    channelTradeNo = settled.channelTradeNo();
                }
            } else {
                PayCallbackHandler handler = requireCallbackHandler();
                String logicalKey = PayLogicalKeySupport.buildLogicalKey(tenantId, entity.getMerchantCode());
                Map<String, String> headers = parseHeadersJson(entity.getHeadersJson());
                PayNotifyExecutionContext.begin();
                PayCallbackResponse resp;
                try {
                    resp = TenantContextHolder.runWithTenant(tenantId, () -> {
                        if (channelType == PayChannelType.WECHAT_PAY) {
                            return handler.handleWechat(logicalKey, headers, entity.getRequestBody());
                        }
                        Map<String, String> formParams = parseFormEncodedBody(entity.getRequestBody());
                        return handler.handleAlipay(logicalKey, formParams);
                    });
                } finally {
                    PayNotifyExecutionContext.Capture cap = PayNotifyExecutionContext.endAndClear();
                    if (cap != null && cap.isListenerInvoked()) {
                        if (StringUtils.hasText(cap.getPayOrderNo())) {
                            payOrderNo = cap.getPayOrderNo();
                        }
                        if (StringUtils.hasText(cap.getRefundNo())) {
                            refundNo = cap.getRefundNo();
                        }
                        if (StringUtils.hasText(cap.getChannelTradeNo())) {
                            channelTradeNo = cap.getChannelTradeNo();
                        }
                        newProcessStatus = cap.getProcessStatus();
                        newError = cap.getErrorMessage();
                    } else {
                        newProcessStatus = PROCESS_FAILED;
                        newError = "重放未触发业务状态机回调";
                    }
                }
                if (resp != null && resp.isFail() && PROCESS_PROCESSED.equals(newProcessStatus)) {
                    newProcessStatus = PROCESS_FAILED;
                    newError = resp.getResult() != null ? resp.getResult().getMessage() : "重放返回失败";
                }
            }
        } catch (Exception ex) {
            newProcessStatus = PROCESS_FAILED;
            newError = truncateError(ex.getMessage());
        }

        int nextReplayCount = (entity.getReplayCount() != null ? entity.getReplayCount() : 0) + 1;
        notifyLogMapper.update(null, Wrappers.<ExtPayNotifyLog>lambdaUpdate()
                .eq(ExtPayNotifyLog::getId, entity.getId())
                .eq(ExtPayNotifyLog::getTenantId, tenantId)
                .set(ExtPayNotifyLog::getProcessStatus, newProcessStatus)
                .set(ExtPayNotifyLog::getErrorMessage, truncateError(newError))
                .set(ExtPayNotifyLog::getPayOrderNo, payOrderNo)
                .set(ExtPayNotifyLog::getRefundNo, refundNo)
                .set(ExtPayNotifyLog::getChannelTradeNo, channelTradeNo)
                .set(ExtPayNotifyLog::getReplayCount, nextReplayCount));

        return toDetailVO(requireNotifyLog(id));
    }

    private ResponseEntity<String> handleOfficialNotify(
            PayChannelType channelType,
            ExtPayMerchant merchant,
            Long tenantId,
            String logicalKey,
            String maskedToken,
            PayNotifyInboundRequest inbound,
            String headersJson,
            String truncatedBody,
            long startNanos
    ) {
        PayCallbackHandler handler = callbackHandlerProvider != null ? callbackHandlerProvider.getIfAvailable() : null;
        if (handler == null) {
            ResponseEntity<String> resp = channelType == PayChannelType.ALIPAY
                    ? buildTextResponse(HttpStatus.SERVICE_UNAVAILABLE, "fail")
                    : buildJsonResponse(HttpStatus.SERVICE_UNAVAILABLE, "FAIL", "回调处理器未装配");
            persistLog(tenantId, merchant.getId(), merchant.getMerchantCode(), channelType.name(),
                    maskedToken, EVENT_UNKNOWN, null, null, null,
                    VERIFY_REJECTED, PROCESS_FAILED, resp, inbound.clientIp(),
                    headersJson, truncatedBody, "PayCallbackHandler 未装配", elapsedMs(startNanos));
            return resp;
        }

        PayCallbackResponse callbackResp;
        PayNotifyExecutionContext.Capture capture;
        PayNotifyExecutionContext.begin();
        try {
            if (channelType == PayChannelType.WECHAT_PAY) {
                callbackResp = handler.handleWechat(logicalKey, inbound.whitelistHeaders(), inbound.rawBody());
            } else {
                Map<String, String> params = !inbound.formParams().isEmpty()
                        ? inbound.formParams()
                        : parseFormEncodedBody(inbound.rawBody());
                callbackResp = handler.handleAlipay(logicalKey, params);
            }
        } finally {
            capture = PayNotifyExecutionContext.endAndClear();
        }

        String verifyStatus;
        String processStatus;
        String eventType = EVENT_UNKNOWN;
        String payOrderNo = null;
        String refundNo = null;
        String channelTradeNo = null;
        String errorMessage = null;

        if (capture != null && capture.isListenerInvoked()) {
            verifyStatus = VERIFY_VERIFIED;
            eventType = capture.getNotifyEventType() != null ? capture.getNotifyEventType() : EVENT_UNKNOWN;
            payOrderNo = capture.getPayOrderNo();
            refundNo = capture.getRefundNo();
            channelTradeNo = capture.getChannelTradeNo();
            processStatus = capture.getProcessStatus() != null ? capture.getProcessStatus() : PROCESS_PROCESSED;
            errorMessage = capture.getErrorMessage();
        } else if (callbackResp != null && callbackResp.isFail()) {
            verifyStatus = VERIFY_FAILED;
            processStatus = PROCESS_FAILED;
            errorMessage = callbackResp.getResult() != null ? callbackResp.getResult().getMessage() : "验签失败";
        } else {
            verifyStatus = VERIFY_VERIFIED;
            processStatus = callbackResp != null && callbackResp.isIgnore()
                    ? PROCESS_IGNORED_DUPLICATE
                    : PROCESS_PROCESSED;
        }

        ResponseEntity<String> httpResponse = callbackResp != null
                ? callbackResp.toResponseEntity()
                : buildJsonResponse(HttpStatus.INTERNAL_SERVER_ERROR, "FAIL", "回调响应为空");

        persistLog(tenantId, merchant.getId(), merchant.getMerchantCode(), channelType.name(),
                maskedToken, eventType, payOrderNo, refundNo, channelTradeNo,
                verifyStatus, processStatus, httpResponse, inbound.clientIp(),
                headersJson, truncatedBody, errorMessage, elapsedMs(startNanos));
        return httpResponse;
    }

    private ResponseEntity<String> handleMockNotify(
            ExtPayMerchant merchant,
            Long tenantId,
            String maskedToken,
            PayNotifyInboundRequest inbound,
            String headersJson,
            String truncatedBody,
            long startNanos
    ) {
        if (PayLogicalKeySupport.isProductionProfile(environment) && !properties.isAllowMockInProd()) {
            ResponseEntity<String> resp = buildJsonResponse(HttpStatus.FORBIDDEN, "FAIL", "生产环境禁止 MOCK 回调");
            persistLog(tenantId, merchant.getId(), merchant.getMerchantCode(), PayChannelType.MOCK.name(),
                    maskedToken, EVENT_UNKNOWN, null, null, null,
                    VERIFY_REJECTED, PROCESS_FAILED, resp, inbound.clientIp(),
                    headersJson, truncatedBody, ExtPayResultCode.PAY_MOCK_FORBIDDEN_IN_PROD.getMsg(), elapsedMs(startNanos));
            return resp;
        }

        String tsHeader = getHeaderIgnoreCase(inbound.whitelistHeaders(), HEADER_MOCK_TIMESTAMP);
        String sigHeader = getHeaderIgnoreCase(inbound.whitelistHeaders(), HEADER_MOCK_SIGNATURE);
        if (!isTimestampWithinWindow(tsHeader)) {
            ResponseEntity<String> resp = buildJsonResponse(HttpStatus.BAD_REQUEST, "FAIL", "签名或时间戳校验失败");
            persistLog(tenantId, merchant.getId(), merchant.getMerchantCode(), PayChannelType.MOCK.name(),
                    maskedToken, EVENT_UNKNOWN, null, null, null,
                    VERIFY_FAILED, PROCESS_FAILED, resp, inbound.clientIp(),
                    headersJson, truncatedBody, "MOCK 回调时间戳缺失或超出允许防重放窗口", elapsedMs(startNanos));
            return resp;
        }

        PayMerchantSecretConfig secret = merchantCodec.decodeSecret(merchant.getSecretConfigJson());
        if (!mockExecutor.verifyMockNotifySignature(secret.getMockSecret(), tsHeader, inbound.rawBody(), sigHeader)) {
            ResponseEntity<String> resp = buildJsonResponse(HttpStatus.BAD_REQUEST, "FAIL", "签名或时间戳校验失败");
            persistLog(tenantId, merchant.getId(), merchant.getMerchantCode(), PayChannelType.MOCK.name(),
                    maskedToken, EVENT_UNKNOWN, null, null, null,
                    VERIFY_FAILED, PROCESS_FAILED, resp, inbound.clientIp(),
                    headersJson, truncatedBody, "MOCK 回调 HMAC-SHA256 签名验证失败", elapsedMs(startNanos));
            return resp;
        }

        MockNotifyPayload payload;
        try {
            payload = JsonUtil.parseObject(inbound.rawBody(), MockNotifyPayload.class);
        } catch (Exception ex) {
            ResponseEntity<String> resp = buildJsonResponse(HttpStatus.INTERNAL_SERVER_ERROR, "FAIL", "回调载荷 JSON 无效");
            persistLog(tenantId, merchant.getId(), merchant.getMerchantCode(), PayChannelType.MOCK.name(),
                    maskedToken, EVENT_UNKNOWN, null, null, null,
                    VERIFY_VERIFIED, PROCESS_FAILED, resp, inbound.clientIp(),
                    headersJson, truncatedBody, "MOCK 回调载荷解析失败: " + ex.getMessage(), elapsedMs(startNanos));
            return resp;
        }

        String eventType = payload != null && StringUtils.hasText(payload.getEventType())
                ? payload.getEventType().trim().toUpperCase(Locale.ROOT)
                : EVENT_UNKNOWN;
        String payOrderNo = payload != null ? payload.getPayOrderNo() : null;
        String refundNo = payload != null ? payload.getRefundNo() : null;
        String channelTradeNo = payload != null
                ? (StringUtils.hasText(payload.getChannelTradeNo()) ? payload.getChannelTradeNo() : payload.getChannelRefundNo())
                : null;

        PayTradeSettlementService.SettlementResult settled;
        try {
            settled = dispatchMockPayload(tenantId, payload);
        } catch (Exception ex) {
            settled = PayTradeSettlementService.SettlementResult.failed("处理 MOCK 回调异常: " + ex.getMessage());
        }

        String processStatus = settled.outcome().name();
        String errorMessage = settled.isFailed() ? settled.message() : null;
        ResponseEntity<String> resp = settled.isFailed()
                ? buildJsonResponse(HttpStatus.INTERNAL_SERVER_ERROR, "FAIL", settled.message())
                : buildJsonResponse(HttpStatus.OK, "SUCCESS", "成功");

        persistLog(tenantId, merchant.getId(), merchant.getMerchantCode(), PayChannelType.MOCK.name(),
                maskedToken, eventType,
                StringUtils.hasText(settled.payOrderNo()) ? settled.payOrderNo() : payOrderNo,
                StringUtils.hasText(settled.refundNo()) ? settled.refundNo() : refundNo,
                StringUtils.hasText(settled.channelTradeNo()) ? settled.channelTradeNo() : channelTradeNo,
                VERIFY_VERIFIED, processStatus, resp, inbound.clientIp(),
                headersJson, truncatedBody, errorMessage, elapsedMs(startNanos));
        return resp;
    }

    private PayTradeSettlementService.SettlementResult dispatchMockPayload(Long tenantId, MockNotifyPayload payload) {
        if (payload == null || !StringUtils.hasText(payload.getEventType())) {
            return PayTradeSettlementService.SettlementResult.failed("MOCK 回调缺少 eventType");
        }
        String eventType = payload.getEventType().trim().toUpperCase(Locale.ROOT);
        LocalDateTime occurredAt = PayNoGenerator.parseChannelTime(payload.getOccurredTime(), clock);
        return switch (eventType) {
            case "PAYMENT" -> settlementService.settlePaymentSuccess(
                    tenantId, payload.getPayOrderNo(), payload.getAmount(),
                    payload.getChannelTradeNo(), payload.getPayerIdentity(), occurredAt);
            case "ORDER_CLOSED" -> settlementService.settleOrderClosed(
                    tenantId, payload.getPayOrderNo(), PayOrderState.CLOSED,
                    payload.getCloseReason(), occurredAt);
            case "REFUND" -> {
                String status = StringUtils.hasText(payload.getRefundStatus())
                        ? payload.getRefundStatus().trim().toUpperCase(Locale.ROOT)
                        : "SUCCESS";
                if ("FAILED".equals(status) || "CLOSED".equals(status) || "ABNORMAL".equals(status)) {
                    yield settlementService.settleRefundFailed(tenantId, payload.getRefundNo(), payload.getFailReason());
                }
                yield settlementService.settleRefundSuccess(
                        tenantId, payload.getPayOrderNo(), payload.getRefundNo(),
                        payload.getAmount(), payload.getChannelRefundNo(),
                        payload.getUserReceivedAccount(), occurredAt);
            }
            default -> PayTradeSettlementService.SettlementResult.failed("未知 MOCK 回调事件类型: " + eventType);
        };
    }

    private ResponseEntity<String> rejectInvalidToken(
            PayChannelType channelType,
            String maskedToken,
            PayNotifyInboundRequest inbound,
            String headersJson,
            String truncatedBody,
            long startNanos
    ) {
        ResponseEntity<String> resp = channelType == PayChannelType.ALIPAY
                ? buildTextResponse(HttpStatus.BAD_REQUEST, "fail")
                : buildJsonResponse(HttpStatus.BAD_REQUEST, "FAIL", "通知请求无效");
        persistLog(SolidConstants.PLATFORM_TENANT_ID, null, null, channelType.name(),
                maskedToken, EVENT_UNKNOWN, null, null, null,
                VERIFY_REJECTED, PROCESS_FAILED, resp, inbound.clientIp(),
                headersJson, truncatedBody, ExtPayResultCode.PAY_NOTIFY_TOKEN_INVALID.getMsg(), elapsedMs(startNanos));
        return resp;
    }

    private ExtPayMerchant findMerchantByNotifyToken(String notifyToken) {
        return TenantContextHolder.runWithoutTenant(() -> merchantMapper.selectOne(
                Wrappers.<ExtPayMerchant>lambdaQuery()
                        .eq(ExtPayMerchant::getNotifyToken, notifyToken)
                        .last("LIMIT 1")
        ));
    }

    private boolean isTenantAvailable(Long tenantId) {
        RemoteTenantService service = remoteTenantServiceProvider != null
                ? remoteTenantServiceProvider.getIfAvailable()
                : null;
        if (service == null) {
            return true;
        }
        try {
            return service.isTenantAvailable(tenantId);
        } catch (Exception ex) {
            log.warn("校验回调所属租户状态失败，按 Fail-Closed 拒收: tenantId={}, error={}", tenantId, ex.getMessage());
            return false;
        }
    }

    private boolean isTimestampWithinWindow(String tsHeader) {
        String trimmed = PayLogicalKeySupport.trimToNull(tsHeader);
        if (trimmed == null) {
            return false;
        }
        try {
            long raw = Long.parseLong(trimmed);
            long epochSeconds = trimmed.length() >= 13 ? raw / 1000L : raw;
            long nowSeconds = Instant.now(clock).getEpochSecond();
            long window = Math.max(1L, properties.getNotifyTimestampWindowSeconds());
            return Math.abs(nowSeconds - epochSeconds) <= window;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private void persistLog(
            Long tenantId,
            Long merchantId,
            String merchantCode,
            String channelType,
            String maskedToken,
            String eventType,
            String payOrderNo,
            String refundNo,
            String channelTradeNo,
            String verifyStatus,
            String processStatus,
            ResponseEntity<String> response,
            String clientIp,
            String headersJson,
            String truncatedBody,
            String errorMessage,
            long durationMs
    ) {
        try {
            ExtPayNotifyLog record = new ExtPayNotifyLog();
            record.setTenantId(tenantId != null ? tenantId : SolidConstants.PLATFORM_TENANT_ID);
            record.setMerchantId(merchantId);
            record.setMerchantCode(merchantCode);
            record.setChannelType(channelType);
            record.setNotifyToken(maskedToken);
            record.setNotifyEventType(eventType != null ? eventType : EVENT_UNKNOWN);
            record.setPayOrderNo(payOrderNo);
            record.setRefundNo(refundNo);
            record.setChannelTradeNo(channelTradeNo);
            record.setVerifyStatus(verifyStatus);
            record.setProcessStatus(processStatus);
            record.setHttpStatus(response != null ? response.getStatusCode().value() : 500);
            record.setClientIp(PayLogicalKeySupport.trimToNull(clientIp));
            record.setHeadersJson(headersJson);
            record.setRequestBody(truncatedBody);
            record.setResponseBody(truncateResponseBody(response != null ? response.getBody() : null));
            record.setErrorMessage(truncateError(errorMessage));
            record.setDurationMs(Math.max(0L, durationMs));
            record.setReplayCount(0);
            record.setCreateTime(LocalDateTime.now(clock));
            TenantContextHolder.runWithTenant(record.getTenantId(), () -> notifyLogMapper.insert(record));
        } catch (Exception ex) {
            log.warn("写入支付回调日志失败（不影响通道应答）: channel={}, error={}", channelType, ex.getMessage());
        }
    }

    private ExtPayNotifyLog requireNotifyLog(Long id) {
        if (id == null) {
            throw new BusinessException(CommonResultCode.NOT_FOUND, "通知日志不存在");
        }
        Long tenantId = resolveEffectiveTenantId();
        ExtPayNotifyLog entity = notifyLogMapper.selectOne(Wrappers.<ExtPayNotifyLog>lambdaQuery()
                .eq(ExtPayNotifyLog::getTenantId, tenantId)
                .eq(ExtPayNotifyLog::getId, id)
                .last("LIMIT 1"));
        if (entity == null) {
            throw new BusinessException(CommonResultCode.NOT_FOUND, "通知日志不存在");
        }
        return entity;
    }

    private PayCallbackHandler requireCallbackHandler() {
        PayCallbackHandler handler = callbackHandlerProvider != null ? callbackHandlerProvider.getIfAvailable() : null;
        if (handler == null) {
            throw new BusinessException(ExtPayResultCode.PAY_CHANNEL_CALL_FAILED, "回调处理器尚未装配");
        }
        return handler;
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

    private static PayChannelType parsePathChannel(String rawChannel) {
        if (!StringUtils.hasText(rawChannel)) {
            return null;
        }
        return switch (rawChannel.trim().toLowerCase(Locale.ROOT)) {
            case "wechat" -> PayChannelType.WECHAT_PAY;
            case "alipay" -> PayChannelType.ALIPAY;
            case "mock" -> PayChannelType.MOCK;
            default -> null;
        };
    }

    private static String maskTokenOrPlaceholder(String token) {
        String masked = PayLogicalKeySupport.maskSecret(token);
        return masked != null ? masked : "****";
    }

    private static ResponseEntity<String> buildJsonResponse(HttpStatus status, String code, String message) {
        String body = "{\"code\":\"" + code + "\",\"message\":\"" + escapeJson(message) + "\"}";
        return ResponseEntity.status(status)
                .contentType(MediaType.parseMediaType(JSON_UTF8))
                .body(body);
    }

    private static ResponseEntity<String> buildTextResponse(HttpStatus status, String body) {
        return ResponseEntity.status(status)
                .contentType(MediaType.parseMediaType(TEXT_UTF8))
                .body(body);
    }

    private static String serializeHeaders(Map<String, String> headers) {
        if (headers == null || headers.isEmpty()) {
            return "{}";
        }
        return JsonUtil.toJsonString(headers);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> parseHeadersJson(String headersJson) {
        if (!StringUtils.hasText(headersJson)) {
            return Collections.emptyMap();
        }
        try {
            Map<String, Object> raw = JsonUtil.parseObject(headersJson, Map.class);
            if (raw == null || raw.isEmpty()) {
                return Collections.emptyMap();
            }
            Map<String, String> result = new LinkedHashMap<>();
            raw.forEach((k, v) -> {
                if (k != null && v != null) {
                    result.put(k, String.valueOf(v));
                }
            });
            return result;
        } catch (Exception ex) {
            return Collections.emptyMap();
        }
    }

    private static Map<String, String> parseFormEncodedBody(String rawBody) {
        if (!StringUtils.hasText(rawBody)) {
            return Collections.emptyMap();
        }
        Map<String, String> params = new LinkedHashMap<>();
        for (String pair : rawBody.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int idx = pair.indexOf('=');
            String key = idx >= 0 ? pair.substring(0, idx) : pair;
            String val = idx >= 0 ? pair.substring(idx + 1) : "";
            params.put(
                    URLDecoder.decode(key, StandardCharsets.UTF_8),
                    URLDecoder.decode(val, StandardCharsets.UTF_8)
            );
        }
        return params;
    }

    private static String getHeaderIgnoreCase(Map<String, String> headers, String target) {
        if (headers == null || headers.isEmpty() || !StringUtils.hasText(target)) {
            return null;
        }
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(target)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static void eqIfHasText(
            LambdaQueryWrapper<ExtPayNotifyLog> wrapper,
            com.baomidou.mybatisplus.core.toolkit.support.SFunction<ExtPayNotifyLog, String> column,
            String value
    ) {
        String trimmed = PayLogicalKeySupport.trimToNull(value);
        if (trimmed != null) {
            wrapper.eq(column, trimmed);
        }
    }

    private static String escapeJson(String input) {
        if (input == null) {
            return "";
        }
        return input.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String truncateResponseBody(String body) {
        if (body == null) {
            return null;
        }
        return body.length() <= 500 ? body : body.substring(0, 500);
    }

    private static String truncateError(String msg) {
        if (msg == null) {
            return null;
        }
        return msg.length() <= 480 ? msg : msg.substring(0, 480);
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }

    private static PayNotifyLogPageItemVO toPageItemVO(ExtPayNotifyLog entity) {
        boolean replayable = VERIFY_VERIFIED.equals(entity.getVerifyStatus())
                && PROCESS_FAILED.equals(entity.getProcessStatus());
        return PayNotifyLogPageItemVO.builder()
                .id(entity.getId())
                .merchantId(entity.getMerchantId())
                .merchantCode(entity.getMerchantCode())
                .channelType(entity.getChannelType())
                .notifyTokenMasked(entity.getNotifyToken())
                .notifyEventType(entity.getNotifyEventType())
                .payOrderNo(entity.getPayOrderNo())
                .refundNo(entity.getRefundNo())
                .channelTradeNo(entity.getChannelTradeNo())
                .verifyStatus(entity.getVerifyStatus())
                .processStatus(entity.getProcessStatus())
                .httpStatus(entity.getHttpStatus())
                .clientIp(entity.getClientIp())
                .errorMessage(entity.getErrorMessage())
                .durationMs(entity.getDurationMs())
                .replayCount(entity.getReplayCount())
                .replayable(replayable)
                .createTime(entity.getCreateTime())
                .build();
    }

    private static PayNotifyLogDetailVO toDetailVO(ExtPayNotifyLog entity) {
        boolean replayable = VERIFY_VERIFIED.equals(entity.getVerifyStatus())
                && PROCESS_FAILED.equals(entity.getProcessStatus());
        return PayNotifyLogDetailVO.builder()
                .id(entity.getId())
                .merchantId(entity.getMerchantId())
                .merchantCode(entity.getMerchantCode())
                .channelType(entity.getChannelType())
                .notifyTokenMasked(entity.getNotifyToken())
                .notifyEventType(entity.getNotifyEventType())
                .payOrderNo(entity.getPayOrderNo())
                .refundNo(entity.getRefundNo())
                .channelTradeNo(entity.getChannelTradeNo())
                .verifyStatus(entity.getVerifyStatus())
                .processStatus(entity.getProcessStatus())
                .httpStatus(entity.getHttpStatus())
                .clientIp(entity.getClientIp())
                .headersJson(entity.getHeadersJson())
                .requestBody(entity.getRequestBody())
                .responseBody(entity.getResponseBody())
                .errorMessage(entity.getErrorMessage())
                .durationMs(entity.getDurationMs())
                .replayCount(entity.getReplayCount())
                .replayable(replayable)
                .createTime(entity.getCreateTime())
                .build();
    }
}
