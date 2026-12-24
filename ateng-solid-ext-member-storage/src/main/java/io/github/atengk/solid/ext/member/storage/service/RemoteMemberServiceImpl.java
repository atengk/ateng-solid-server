package io.github.atengk.solid.ext.member.storage.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.solid.ext.member.api.dto.MemberIdentityDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberSummaryDTO;
import io.github.atengk.solid.ext.member.api.service.RemoteMemberService;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberIdentity;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberUser;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberIdentityMapper;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberUserMapper;
import io.github.atengk.solid.ext.member.storage.support.MemberAvatarUrlResolver;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 面向下游业务扩展的 C 端会员只读远程服务实现（支持批量查询防 N+1 与渠道 OpenID 解析）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@RequiredArgsConstructor
public class RemoteMemberServiceImpl implements RemoteMemberService {

    private final ExtMemberUserMapper userMapper;
    private final ExtMemberIdentityMapper identityMapper;
    private final MemberAvatarUrlResolver avatarUrlResolver;

    @Override
    public MemberSummaryDTO getMemberById(Long tenantId, Long memberId) {
        if (tenantId == null || memberId == null) {
            return null;
        }
        ExtMemberUser entity = TenantContextHolder.runWithTenant(tenantId, () -> userMapper.selectOne(
                Wrappers.<ExtMemberUser>lambdaQuery()
                        .eq(ExtMemberUser::getTenantId, tenantId)
                        .eq(ExtMemberUser::getId, memberId)
        ));
        return entity == null ? null : toSummaryDTO(entity);
    }

    @Override
    public List<MemberSummaryDTO> listMembersByIds(Long tenantId, Collection<Long> memberIds) {
        if (tenantId == null || CollectionUtils.isEmpty(memberIds)) {
            return Collections.emptyList();
        }
        Set<Long> uniqueIds = new LinkedHashSet<>(memberIds.size());
        for (Long id : memberIds) {
            if (id != null && id > 0L) {
                uniqueIds.add(id);
            }
        }
        if (uniqueIds.isEmpty()) {
            return Collections.emptyList();
        }
        List<ExtMemberUser> entities = TenantContextHolder.runWithTenant(tenantId, () -> userMapper.selectList(
                Wrappers.<ExtMemberUser>lambdaQuery()
                        .eq(ExtMemberUser::getTenantId, tenantId)
                        .in(ExtMemberUser::getId, uniqueIds)
        ));
        if (CollectionUtils.isEmpty(entities)) {
            return Collections.emptyList();
        }
        Map<Long, ExtMemberUser> byId = new LinkedHashMap<>(entities.size());
        for (ExtMemberUser entity : entities) {
            if (entity != null && entity.getId() != null) {
                byId.putIfAbsent(entity.getId(), entity);
            }
        }
        List<MemberSummaryDTO> result = new ArrayList<>(byId.size());
        for (Long id : uniqueIds) {
            ExtMemberUser entity = byId.get(id);
            if (entity != null) {
                result.add(toSummaryDTO(entity));
            }
        }
        return result.isEmpty() ? Collections.emptyList() : result;
    }

    @Override
    public String findMemberOpenId(Long tenantId, Long memberId, String channelType, String appId) {
        if (tenantId == null || memberId == null || !StringUtils.hasText(channelType) || !StringUtils.hasText(appId)) {
            return null;
        }
        String normalizedChannel = channelType.trim();
        String normalizedAppId = appId.trim();
        ExtMemberIdentity identity = TenantContextHolder.runWithTenant(tenantId, () -> identityMapper.selectOne(
                Wrappers.<ExtMemberIdentity>lambdaQuery()
                        .select(ExtMemberIdentity::getOpenId)
                        .eq(ExtMemberIdentity::getTenantId, tenantId)
                        .eq(ExtMemberIdentity::getMemberId, memberId)
                        .eq(ExtMemberIdentity::getChannelType, normalizedChannel)
                        .eq(ExtMemberIdentity::getAppId, normalizedAppId)
                        .last("LIMIT 1")
        ));
        return identity != null && StringUtils.hasText(identity.getOpenId()) ? identity.getOpenId() : null;
    }

    @Override
    public List<MemberIdentityDTO> listMemberIdentities(Long tenantId, Long memberId) {
        if (tenantId == null || memberId == null) {
            return Collections.emptyList();
        }
        List<ExtMemberIdentity> identities = TenantContextHolder.runWithTenant(tenantId, () -> identityMapper.selectList(
                Wrappers.<ExtMemberIdentity>lambdaQuery()
                        .eq(ExtMemberIdentity::getTenantId, tenantId)
                        .eq(ExtMemberIdentity::getMemberId, memberId)
                        .orderByAsc(ExtMemberIdentity::getBoundTime)
        ));
        if (CollectionUtils.isEmpty(identities)) {
            return Collections.emptyList();
        }
        return identities.stream().map(RemoteMemberServiceImpl::toIdentityDTO).toList();
    }

    private MemberSummaryDTO toSummaryDTO(ExtMemberUser entity) {
        return MemberSummaryDTO.builder()
                .memberId(entity.getId())
                .tenantId(entity.getTenantId())
                .memberNo(entity.getMemberNo())
                .nickname(entity.getNickname())
                .avatarUrl(avatarUrlResolver != null ? avatarUrlResolver.resolve(entity.getAvatarUrl()) : entity.getAvatarUrl())
                .phone(entity.getPhone())
                .gender(entity.getGender())
                .status(entity.getStatus())
                .registerChannel(entity.getRegisterChannel())
                .lastLoginTime(entity.getLastLoginTime())
                .build();
    }

    public static MemberIdentityDTO toIdentityDTO(ExtMemberIdentity entity) {
        return MemberIdentityDTO.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .memberId(entity.getMemberId())
                .channelType(entity.getChannelType())
                .appId(entity.getAppId())
                .openId(entity.getOpenId())
                .unionId(entity.getUnionId())
                .boundTime(entity.getBoundTime())
                .lastLoginTime(entity.getLastLoginTime())
                .build();
    }
}
