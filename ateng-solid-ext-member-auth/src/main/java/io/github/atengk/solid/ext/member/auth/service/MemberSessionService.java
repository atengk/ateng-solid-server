package io.github.atengk.solid.ext.member.auth.service;

import cn.dev33.satoken.stp.StpLogic;
import cn.dev33.satoken.stp.parameter.SaLoginParameter;
import io.github.atengk.boot.satoken.model.LoginUser;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.ext.member.api.dto.MemberLoginResultDTO;
import io.github.atengk.solid.ext.member.api.properties.SolidExtMemberProperties;
import io.github.atengk.solid.ext.member.auth.vo.MemberLoginVO;
import lombok.RequiredArgsConstructor;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.Collections;

/**
 * C 端会员独立会话（{@code satoken-app}）签发与单设备注销服务，严禁写入后台 {@code sys_login_log}。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@RequiredArgsConstructor
public class MemberSessionService {

    /**
     * 终端会话扩展属性键：签发时刻 Unix 秒级时间戳（供高危操作再认证窗口核验）
     */
    public static final String TERMINAL_EXTRA_LOGIN_AT_EPOCH_SEC = "loginAtEpochSec";

    private final SolidExtMemberProperties properties;

    /**
     * 为认证通过的会员签发独立 {@code satoken-app} 令牌，并按配置覆写 {@code timeout} 与 {@code activeTimeout}。
     *
     * @param result   存储切片返回的会员登录摘要
     * @param clientIp 客户端来源 IP（可空）
     * @return C 端登录响应视图
     */
    public MemberLoginVO issueAppSession(MemberLoginResultDTO result, String clientIp) {
        LoginUser loginUser = LoginUser.builder()
                .userId(String.valueOf(result.getMemberId()))
                .userAccount(result.getMemberNo())
                .userName(result.getNickname())
                .userType(SolidConstants.APP_LOGIN_TYPE)
                .tenantId(String.valueOf(result.getTenantId()))
                .roles(Collections.emptySet())
                .permissions(Collections.emptySet())
                .build();

        SaLoginParameter loginParameter = new SaLoginParameter()
                .setTimeout(properties.resolveTokenTimeoutSeconds())
                .setActiveTimeout(properties.resolveActiveTimeoutSeconds());
        if (StringUtils.hasText(result.getDeviceType())) {
            loginParameter.setDeviceType(result.getDeviceType().trim());
        }
        if (StringUtils.hasText(clientIp)) {
            loginParameter.setTerminalExtra("loginIp", clientIp.trim());
        }
        loginParameter.setTerminalExtra(TERMINAL_EXTRA_LOGIN_AT_EPOCH_SEC, Instant.now().getEpochSecond());

        LoginHelper.login(SolidConstants.APP_LOGIN_TYPE, loginUser, loginParameter);

        StpLogic stpLogic = LoginHelper.getStpLogic(SolidConstants.APP_LOGIN_TYPE);
        return MemberLoginVO.builder()
                .tokenName(stpLogic.getTokenName())
                .tokenValue(LoginHelper.getTokenValue(SolidConstants.APP_LOGIN_TYPE))
                .expireIn(LoginHelper.getTokenTimeout(SolidConstants.APP_LOGIN_TYPE))
                .memberId(result.getMemberId())
                .memberNo(result.getMemberNo())
                .nickname(result.getNickname())
                .avatarUrl(result.getAvatarUrl())
                .phoneBound(result.isPhoneBound())
                .newMember(result.isNewMember())
                .build();
    }

    /**
     * 仅注销当前请求携带的 {@code satoken-app} 设备令牌，不影响同账号其他设备并行在线会话。
     */
    public void logoutCurrentDevice() {
        LoginHelper.logout(SolidConstants.APP_LOGIN_TYPE);
    }
}
