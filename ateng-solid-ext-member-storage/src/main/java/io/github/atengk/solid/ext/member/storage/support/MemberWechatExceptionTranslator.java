package io.github.atengk.solid.ext.member.storage.support;

import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.wechat.mp.exception.WechatMpException;
import io.github.atengk.boot.wechat.mp.exception.WechatMpResultCode;
import io.github.atengk.solid.ext.member.api.result.ExtMemberResultCode;

/**
 * 微信小程序底座异常到 {@code ext-member} 独占错误码的无 cause 转译工具，
 * 避免底座异常类型穿透 Dubbo 跨服序列化白名单。
 *
 * @author Ateng
 * @since 2026-12-24
 */
public final class MemberWechatExceptionTranslator {

    private MemberWechatExceptionTranslator() {
    }

    /**
     * 将 {@link WechatMpException} 精确转译为纯 {@link BusinessException}（不透传原始 cause）。
     *
     * @param ex 微信底座异常
     * @return 对应业务异常
     */
    public static BusinessException translate(WechatMpException ex) {
        if (ex == null || ex.getResultCode() == null) {
            return new BusinessException(ExtMemberResultCode.WECHAT_API_FAILED);
        }
        Integer code = ex.getResultCode().getCode();
        if (WechatMpResultCode.CODE2SESSION_FAILED.getCode().equals(code)) {
            return new BusinessException(ExtMemberResultCode.WECHAT_LOGIN_FAILED);
        }
        if (WechatMpResultCode.PHONE_NUMBER_FETCH_FAILED.getCode().equals(code)) {
            return new BusinessException(ExtMemberResultCode.WECHAT_PHONE_FAILED);
        }
        if (WechatMpResultCode.QRCODE_GENERATE_FAILED.getCode().equals(code)) {
            return new BusinessException(ExtMemberResultCode.WECHAT_QRCODE_FAILED);
        }
        if (WechatMpResultCode.APP_NOT_FOUND.getCode().equals(code)) {
            return new BusinessException(ExtMemberResultCode.CLIENT_NOT_FOUND);
        }
        if (WechatMpResultCode.APP_DISABLED.getCode().equals(code)) {
            return new BusinessException(ExtMemberResultCode.CLIENT_DISABLED);
        }
        if (WechatMpResultCode.CONFIG_INVALID.getCode().equals(code)
                || WechatMpResultCode.INVALID_PARAMETER.getCode().equals(code)) {
            return new BusinessException(ExtMemberResultCode.CLIENT_CONFIG_INVALID);
        }
        return new BusinessException(ExtMemberResultCode.WECHAT_API_FAILED);
    }

    /**
     * 提取面向运维探活接口的脱敏失败摘要（不回传微信原始令牌或密钥）。
     *
     * @param ex 异常实例
     * @return 脱敏摘要文本
     */
    public static String summarizeProbeError(Throwable ex) {
        if (ex instanceof WechatMpException wxEx) {
            StringBuilder summary = new StringBuilder();
            summary.append(wxEx.getResultCode() != null ? wxEx.getResultCode().getMsg() : ExtMemberResultCode.WECHAT_API_FAILED.getMsg());
            if (wxEx.getWechatErrCode() != null) {
                summary.append(" (errcode=").append(wxEx.getWechatErrCode()).append(')');
            }
            return summary.toString();
        }
        if (ex instanceof BusinessException bizEx) {
            return bizEx.getMsg();
        }
        return ExtMemberResultCode.WECHAT_API_FAILED.getMsg();
    }
}
