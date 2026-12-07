package io.github.atengk.solid.ext.auth.otp.service;

import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.common.spi.auth.AuthKernelSupport;
import io.github.atengk.solid.common.spi.auth.ResolvedAuthTenant;
import io.github.atengk.solid.ext.auth.otp.enums.ExtAuthOtpResultCode;
import io.github.atengk.solid.ext.auth.otp.enums.OtpChannel;
import io.github.atengk.solid.ext.auth.otp.properties.SolidExtAuthOtpProperties;
import io.github.atengk.solid.ext.auth.otp.request.SendOtpRequest;
import io.github.atengk.solid.ext.auth.otp.sender.OtpChannelSender;
import io.github.atengk.solid.ext.auth.otp.store.OtpCodeStore;
import io.github.atengk.solid.ext.auth.otp.support.OtpTargetNormalizer;
import io.github.atengk.solid.ext.auth.otp.vo.SendOtpVO;
import io.github.atengk.solid.system.api.dto.AdminAuthUserDTO;
import io.github.atengk.solid.system.api.service.RemoteUserService;
import lombok.extern.slf4j.Slf4j;

import java.security.SecureRandom;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 双通道验证码发送编排核心服务：严格执行 9 步串行安全防线、防枚举静默冷却与发信失败局部回滚。
 *
 * @author Ateng
 * @since 2026-12-07
 */
@Slf4j
public class ExtAuthOtpService {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private final SolidExtAuthOtpProperties otpProperties;
    private final AuthKernelSupport authKernelSupport;
    private final RemoteUserService remoteUserService;
    private final OtpCodeStore otpCodeStore;
    private final Map<OtpChannel, OtpChannelSender> senderMap;

    /**
     * 构造验证码发送核心编排服务。
     *
     * @param otpProperties     扩展强类型配置
     * @param authKernelSupport 认证内核通用支撑 SPI
     * @param remoteUserService 用户远程定界查询契约
     * @param otpCodeStore      三维验证码存储
     * @param senders           已注册的通道发送器集合
     */
    public ExtAuthOtpService(
            SolidExtAuthOtpProperties otpProperties,
            AuthKernelSupport authKernelSupport,
            RemoteUserService remoteUserService,
            OtpCodeStore otpCodeStore,
            List<OtpChannelSender> senders
    ) {
        this.otpProperties = otpProperties;
        this.authKernelSupport = authKernelSupport;
        this.remoteUserService = remoteUserService;
        this.otpCodeStore = otpCodeStore;
        EnumMap<OtpChannel, OtpChannelSender> map = new EnumMap<>(OtpChannel.class);
        if (senders != null) {
            for (OtpChannelSender sender : senders) {
                if (sender != null && sender.getChannel() != null) {
                    map.put(sender.getChannel(), sender);
                }
            }
        }
        this.senderMap = Map.copyOf(map);
    }

    /**
     * 执行匿名发码 9 步安全防线并触发同步通道投递。
     *
     * @param request        发码请求载荷
     * @param tenantIdHeader 可选 {@code X-Tenant-Id} 请求头兜底值
     * @param clientIp       客户端来源 IP
     * @return 同口径脱敏发码响应视图
     */
    public SendOtpVO sendOtp(SendOtpRequest request, String tenantIdHeader, String clientIp) {
        // 1. 校验总开关及具体短信/邮箱子通道开关（先校验通道本身以避免未启用通道泄露或旁路）
        OtpChannel channel = request != null ? OtpChannel.fromCode(request.getChannel()) : null;
        if (channel == null || !otpProperties.isChannelEnabled(channel)) {
            throw new BusinessException(ExtAuthOtpResultCode.OTP_CHANNEL_DISABLED);
        }

        // 2. 格式强校验并归一化目标
        String normalizedTarget = OtpTargetNormalizer.normalizeAndValidate(channel, request.getTarget());

        // 3. 解析并验证目标租户可用性（101005）
        ResolvedAuthTenant tenant = authKernelSupport.resolveAvailableTenant(
                request.getTenantCode(), tenantIdHeader
        );

        // 4. 通道隔离前置防爆破检锁（锁定期间直接阻断发码，防止消费配额或短信资费）
        String lockAccountKey = channel.buildLockAccountKey(normalizedTarget);
        authKernelSupport.assertNotLocked(
                tenant.tenantId(), SolidConstants.ADMIN_LOGIN_TYPE, lockAccountKey, clientIp
        );

        // 5. 前移核验并消费一次一密图形验证码（防刷先于冷却/配额）
        authKernelSupport.verifyCaptchaIfEnabled(request.getCaptchaKey(), request.getCaptchaCode());

        // 6. 检查重发冷却（112005）与目标/IP 分级配额（112006）
        otpCodeStore.checkSendAllowed(tenant.tenantId(), channel, normalizedTarget, clientIp, otpProperties);

        // 7. 在显式租户定界内精确匹配正常在职用户
        AdminAuthUserDTO user = TenantContextHolder.runWithTenant(tenant.tenantId(), () -> switch (channel) {
            case SMS -> remoteUserService.getAuthUserByPhone(tenant.tenantId(), normalizedTarget);
            case EMAIL -> remoteUserService.getAuthUserByEmail(tenant.tenantId(), normalizedTarget);
        });
        String maskedTarget = OtpTargetNormalizer.maskTarget(channel, normalizedTarget);

        if (user == null || !CommonStatusEnum.NORMAL.getCode().equals(user.getStatus())) {
            if (otpProperties.isHideAccountNotFound()) {
                otpCodeStore.recordSilentSend(
                        tenant.tenantId(), channel, normalizedTarget, clientIp, otpProperties
                );
                log.warn("OTP 防枚举静默发码（账号不存在或已停用），已写冷却并跳过外部发信: tenantId={}, channel={}, target={}",
                        tenant.tenantId(), channel.getCode(), maskedTarget);
                return SendOtpVO.builder()
                        .maskedTarget(maskedTarget)
                        .expireSeconds(otpProperties.getExpireSeconds())
                        .resendCooldownSeconds(otpProperties.getResendCooldownSeconds())
                        .build();
            }
            if (user == null) {
                throw new BusinessException(ExtAuthOtpResultCode.OTP_ACCOUNT_NOT_FOUND);
            }
            throw new BusinessException(SolidConstants.ACCOUNT_DISABLED_CODE, SolidConstants.ACCOUNT_DISABLED_MSG);
        }

        // 8. SecureRandom 制码并原子写码/冷却/扣频控
        String code = generateNumericCode(otpProperties.getCodeLength());
        otpCodeStore.issueCode(tenant.tenantId(), channel, normalizedTarget, clientIp, code, otpProperties);

        // 9. 同步调通道发信（失败局部回滚刚写入的码与冷却，绝不退还小时/天防刷计数）
        OtpChannelSender sender = senderMap.get(channel);
        if (sender == null) {
            safeRollback(tenant.tenantId(), channel, normalizedTarget, code);
            throw new BusinessException(ExtAuthOtpResultCode.OTP_DELIVERY_FAILED);
        }
        try {
            sender.send(normalizedTarget, code, otpProperties.getExpireSeconds());
        } catch (RuntimeException ex) {
            safeRollback(tenant.tenantId(), channel, normalizedTarget, code);
            if (ex instanceof BusinessException biz
                    && ExtAuthOtpResultCode.OTP_DELIVERY_FAILED.getCode().equals(biz.getCode())) {
                throw biz;
            }
            throw new BusinessException(ExtAuthOtpResultCode.OTP_DELIVERY_FAILED, ex);
        }

        return SendOtpVO.builder()
                .maskedTarget(maskedTarget)
                .expireSeconds(otpProperties.getExpireSeconds())
                .resendCooldownSeconds(otpProperties.getResendCooldownSeconds())
                .build();
    }

    private void safeRollback(Long tenantId, OtpChannel channel, String normalizedTarget, String code) {
        try {
            otpCodeStore.rollbackIssuedCode(tenantId, channel, normalizedTarget, code);
        } catch (RuntimeException rollbackEx) {
            log.error("发信失败后回滚验证码状态异常: tenantId={}, channel={}, target={}",
                    tenantId, channel.getCode(), OtpTargetNormalizer.maskTarget(channel, normalizedTarget), rollbackEx);
        }
    }

    private static String generateNumericCode(int length) {
        StringBuilder builder = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            builder.append(SECURE_RANDOM.nextInt(10));
        }
        return builder.toString();
    }
}
