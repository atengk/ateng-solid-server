package io.github.atengk.solid.cloud.system.facade;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.member.api.command.AppleLoginCommand;
import io.github.atengk.solid.ext.member.api.command.CheckAppVersionCommand;
import io.github.atengk.solid.ext.member.api.command.MockMemberLoginCommand;
import io.github.atengk.solid.ext.member.api.command.ResolveMemberBootConfigCommand;
import io.github.atengk.solid.ext.member.api.command.SmsMemberLoginCommand;
import io.github.atengk.solid.ext.member.api.command.WechatAppLoginCommand;
import io.github.atengk.solid.ext.member.api.command.WechatMpLoginCommand;
import io.github.atengk.solid.ext.member.api.dto.MemberAppVersionCheckDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberBootConfigDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberLoginResultDTO;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberAuthService;
import lombok.RequiredArgsConstructor;
import org.apache.dubbo.config.annotation.DubboService;
import org.springframework.beans.factory.ObjectProvider;

/**
 * C 端会员认证委托远程服务 Dubbo 3 Triple 薄门面，1:1 委托至可选的 {@link RemoteMemberAuthService} 持久化实现；
 * 物理隔离微信 {@code appSecret} 与瞬时 {@code session_key} 不跨服出境，扩展未启用时 Fail-Closed 抛出 {@code 503}。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@DubboService
@RequiredArgsConstructor
public class RemoteMemberAuthDubboFacade implements RemoteMemberAuthService {

    private final ObjectProvider<RemoteMemberAuthService> delegateProvider;

    @Override
    public MemberBootConfigDTO resolveBootConfig(ResolveMemberBootConfigCommand command) {
        return requireDelegate().resolveBootConfig(command);
    }

    @Override
    public MemberLoginResultDTO loginByWechatMp(WechatMpLoginCommand command) {
        return requireDelegate().loginByWechatMp(command);
    }

    @Override
    public MemberLoginResultDTO loginByWechatApp(WechatAppLoginCommand command) {
        return requireDelegate().loginByWechatApp(command);
    }

    @Override
    public MemberLoginResultDTO loginByApple(AppleLoginCommand command) {
        return requireDelegate().loginByApple(command);
    }

    @Override
    public MemberLoginResultDTO loginOrRegisterBySms(SmsMemberLoginCommand command) {
        return requireDelegate().loginOrRegisterBySms(command);
    }

    @Override
    public boolean isPhoneDisabled(Long tenantId, String phone) {
        return requireDelegate().isPhoneDisabled(tenantId, phone);
    }

    @Override
    public String getMemberBoundPhone(Long tenantId, Long memberId) {
        return requireDelegate().getMemberBoundPhone(tenantId, memberId);
    }

    @Override
    public MemberLoginResultDTO loginByMock(MockMemberLoginCommand command) {
        return requireDelegate().loginByMock(command);
    }

    @Override
    public MemberAppVersionCheckDTO checkAppVersion(CheckAppVersionCommand command) {
        return requireDelegate().checkAppVersion(command);
    }

    private RemoteMemberAuthService requireDelegate() {
        RemoteMemberAuthService delegate = delegateProvider.orderedStream()
                .filter(candidate -> candidate != this && !(candidate instanceof RemoteMemberAuthDubboFacade))
                .findFirst()
                .orElse(null);
        if (delegate == null) {
            throw new BusinessException(
                    CommonResultCode.SERVICE_UNAVAILABLE,
                    "C 端会员认证服务未启用或跨服务配置不一致"
            );
        }
        return delegate;
    }
}
