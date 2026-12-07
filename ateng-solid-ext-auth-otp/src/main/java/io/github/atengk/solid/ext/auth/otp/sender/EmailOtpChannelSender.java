package io.github.atengk.solid.ext.auth.otp.sender;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.mail.model.MailSendResult;
import io.github.atengk.boot.mail.template.MailTemplate;
import io.github.atengk.solid.ext.auth.otp.enums.ExtAuthOtpResultCode;
import io.github.atengk.solid.ext.auth.otp.enums.OtpChannel;
import io.github.atengk.solid.ext.auth.otp.properties.SolidExtAuthOtpProperties;
import io.github.atengk.solid.ext.auth.otp.support.OtpTargetNormalizer;
import io.github.atengk.solid.ext.auth.otp.support.ProdProfileSupport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;
import org.springframework.web.util.HtmlUtils;

/**
 * 邮箱验证码同步发信适配器：弱注入 {@link MailTemplate}、固化防注入静态 HTML 模板，并提供非生产受控 {@code dev-log-only} 兜底。
 *
 * @author Ateng
 * @since 2026-12-07
 */
@Slf4j
@RequiredArgsConstructor
public class EmailOtpChannelSender implements OtpChannelSender {

    private static final String DEFAULT_SUBJECT = "登录验证码";
    private static final String DEFAULT_BRAND_NAME = "Ateng Solid";

    private static final String STATIC_EMAIL_HTML_TEMPLATE = """
            <!DOCTYPE html>
            <html lang="zh-CN">
            <body style="font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif; color: #1f2937; line-height: 1.6;">
              <div style="max-width: 520px; margin: 24px auto; padding: 24px; border: 1px solid #e5e7eb; border-radius: 8px;">
                <h2 style="margin: 0 0 12px; font-size: 18px; color: #111827;">%s 登录验证码</h2>
                <p style="margin: 0 0 16px;">您本次登录的一次性验证码如下：</p>
                <div style="font-size: 28px; font-weight: 700; letter-spacing: 6px; color: #2563eb; margin: 16px 0;">%s</div>
                <p style="margin: 0; font-size: 13px; color: #6b7280;">验证码有效期为 %d 分钟，请勿向他人泄露。如非本人操作，请忽略此邮件。</p>
              </div>
            </body>
            </html>
            """;

    private final ObjectProvider<MailTemplate> mailTemplateProvider;
    private final SolidExtAuthOtpProperties otpProperties;
    private final Environment environment;

    @Override
    public OtpChannel getChannel() {
        return OtpChannel.EMAIL;
    }

    @Override
    public void send(String normalizedTarget, String code, int expireSeconds) {
        SolidExtAuthOtpProperties.Email emailConfig = otpProperties.getEmail();
        String maskedTarget = OtpTargetNormalizer.maskTarget(OtpChannel.EMAIL, normalizedTarget);
        long expireMinutes = Math.max(1L, (expireSeconds + 59L) / 60L);

        if (emailConfig.isDevLogOnly()) {
            if (ProdProfileSupport.isProdProfileActive(environment)) {
                throw new BusinessException(ExtAuthOtpResultCode.OTP_DELIVERY_FAILED, "生产环境禁止开启邮件日志沙箱模式");
            }
            log.info("[EXT-AUTH-OTP DEV-LOG-ONLY] 模拟发送邮箱登录验证码: target={}, expireMinutes={}",
                    maskedTarget, expireMinutes);
            return;
        }

        MailTemplate mailTemplate = mailTemplateProvider.getIfAvailable();
        if (mailTemplate == null) {
            log.warn("邮件发送底座 MailTemplate 未装配，无法投递验证码: target={}", maskedTarget);
            throw new BusinessException(ExtAuthOtpResultCode.OTP_DELIVERY_FAILED);
        }

        String subject = StringUtils.hasText(emailConfig.getSubject())
                ? emailConfig.getSubject().trim()
                : DEFAULT_SUBJECT;
        String safeBrandName = HtmlUtils.htmlEscape(
                StringUtils.hasText(emailConfig.getBrandName())
                        ? emailConfig.getBrandName().trim()
                        : DEFAULT_BRAND_NAME
        );
        String html = STATIC_EMAIL_HTML_TEMPLATE.formatted(safeBrandName, code, expireMinutes);

        try {
            MailSendResult result = StringUtils.hasText(emailConfig.getAccount())
                    ? mailTemplate.sendHtml(emailConfig.getAccount().trim(), normalizedTarget, subject, html)
                    : mailTemplate.sendHtml(normalizedTarget, subject, html);
            if (result == null || !result.isSuccess()) {
                log.warn("邮箱验证码发信返回失败回执: target={}", maskedTarget);
                throw new BusinessException(ExtAuthOtpResultCode.OTP_DELIVERY_FAILED);
            }
        } catch (BusinessException ex) {
            if (ExtAuthOtpResultCode.OTP_DELIVERY_FAILED.getCode().equals(ex.getCode())) {
                throw ex;
            }
            log.warn("邮箱验证码发信触发底座异常: target={}, message={}", maskedTarget, ex.getMessage());
            throw new BusinessException(ExtAuthOtpResultCode.OTP_DELIVERY_FAILED, ex);
        } catch (RuntimeException ex) {
            log.warn("邮箱验证码发信失败: target={}, message={}", maskedTarget, ex.getMessage());
            throw new BusinessException(ExtAuthOtpResultCode.OTP_DELIVERY_FAILED, ex);
        }
    }
}
