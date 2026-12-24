package io.github.atengk.solid.cloud.system.facade;

import io.github.atengk.boot.core.code.CommonResultCode;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.solid.ext.member.api.dto.MemberIdentityDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberSummaryDTO;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberService;
import lombok.RequiredArgsConstructor;
import org.apache.dubbo.config.annotation.DubboService;
import org.springframework.beans.factory.ObjectProvider;

import java.util.Collection;
import java.util.List;

/**
 * C 端会员只读远程服务 Dubbo 3 Triple 薄门面，1:1 委托至可选的 {@link RemoteMemberService} 持久化实现；
 * 扩展未启用时保持正常启动，跨壳误调用时 Fail-Closed 抛出 {@code 503}。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@DubboService
@RequiredArgsConstructor
public class RemoteMemberDubboFacade implements RemoteMemberService {

    private final ObjectProvider<RemoteMemberService> delegateProvider;

    @Override
    public MemberSummaryDTO getMemberById(Long tenantId, Long memberId) {
        return requireDelegate().getMemberById(tenantId, memberId);
    }

    @Override
    public List<MemberSummaryDTO> listMembersByIds(Long tenantId, Collection<Long> memberIds) {
        return requireDelegate().listMembersByIds(tenantId, memberIds);
    }

    @Override
    public String findMemberOpenId(Long tenantId, Long memberId, String channelType, String appId) {
        return requireDelegate().findMemberOpenId(tenantId, memberId, channelType, appId);
    }

    @Override
    public List<MemberIdentityDTO> listMemberIdentities(Long tenantId, Long memberId) {
        return requireDelegate().listMemberIdentities(tenantId, memberId);
    }

    private RemoteMemberService requireDelegate() {
        RemoteMemberService delegate = delegateProvider.orderedStream()
                .filter(candidate -> candidate != this && !(candidate instanceof RemoteMemberDubboFacade))
                .findFirst()
                .orElse(null);
        if (delegate == null) {
            throw new BusinessException(
                    CommonResultCode.SERVICE_UNAVAILABLE,
                    "C 端会员服务未启用或跨服务配置不一致"
            );
        }
        return delegate;
    }
}
