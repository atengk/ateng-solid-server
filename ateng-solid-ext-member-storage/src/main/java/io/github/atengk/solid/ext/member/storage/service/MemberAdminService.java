package io.github.atengk.solid.ext.member.storage.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.atengk.boot.core.context.TenantContextHolder;
import io.github.atengk.boot.core.exception.BusinessException;
import io.github.atengk.boot.core.model.PageResult;
import io.github.atengk.boot.satoken.util.LoginHelper;
import io.github.atengk.solid.common.constant.SolidConstants;
import io.github.atengk.solid.common.enums.CommonStatusEnum;
import io.github.atengk.solid.ext.member.api.dto.MemberIdentityDTO;
import io.github.atengk.solid.ext.member.api.result.ExtMemberResultCode;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberIdentity;
import io.github.atengk.solid.ext.member.storage.entity.ExtMemberUser;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberIdentityMapper;
import io.github.atengk.solid.ext.member.storage.mapper.ExtMemberUserMapper;
import io.github.atengk.solid.ext.member.storage.request.MemberStatusUpdateRequest;
import io.github.atengk.solid.ext.member.storage.request.MemberUserPageQuery;
import io.github.atengk.solid.ext.member.storage.request.MemberUserUpdateRequest;
import io.github.atengk.solid.ext.member.storage.support.MemberAvatarUrlResolver;
import io.github.atengk.solid.ext.member.storage.support.MemberCryptoSupport;
import io.github.atengk.solid.ext.member.storage.vo.MemberAdminDetailVO;
import io.github.atengk.solid.ext.member.storage.vo.MemberAdminPageItemVO;
import lombok.RequiredArgsConstructor;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.Collections;
import java.util.List;

/**
 * 后台 C 端会员治理业务服务（支持精确手机号检索、脱敏列表与明文详情口径、停用即时全端强退）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@RequiredArgsConstructor
public class MemberAdminService {

    private final ExtMemberUserMapper userMapper;
    private final ExtMemberIdentityMapper identityMapper;
    private final MemberAvatarUrlResolver avatarUrlResolver;

    /**
     * 分页检索当前租户会员（手机号采用确定性密文精确匹配，出参经 {@code @FieldSensitive} 动态脱敏）。
     *
     * @param query 分页与筛选参数
     * @return 标准分页结果
     */
    public PageResult<MemberAdminPageItemVO> pageMembers(MemberUserPageQuery query) {
        long tenantId = currentTenantId();
        LambdaQueryWrapper<ExtMemberUser> wrapper = Wrappers.<ExtMemberUser>lambdaQuery()
                .eq(ExtMemberUser::getTenantId, tenantId)
                .orderByDesc(ExtMemberUser::getCreateTime);
        if (query != null) {
            if (StringUtils.hasText(query.getMemberNo())) {
                wrapper.eq(ExtMemberUser::getMemberNo, query.getMemberNo().trim());
            }
            if (StringUtils.hasText(query.getPhone())) {
                String encrypted = MemberCryptoSupport.encryptPhoneForQuery(query.getPhone());
                wrapper.eq(ExtMemberUser::getPhone, encrypted);
            }
            if (StringUtils.hasText(query.getNickname())) {
                wrapper.like(ExtMemberUser::getNickname, query.getNickname().trim());
            }
            if (query.getStatus() != null) {
                wrapper.eq(ExtMemberUser::getStatus, query.getStatus());
            }
            if (StringUtils.hasText(query.getRegisterChannel())) {
                wrapper.eq(ExtMemberUser::getRegisterChannel, query.getRegisterChannel().trim());
            }
            if (query.getCreateTimeStart() != null) {
                wrapper.ge(ExtMemberUser::getCreateTime, query.getCreateTimeStart());
            }
            if (query.getCreateTimeEnd() != null) {
                wrapper.le(ExtMemberUser::getCreateTime, query.getCreateTimeEnd());
            }
        }
        long pageNum = query != null ? query.safeCurrent() : 1L;
        long pageSize = query != null ? query.safeSize() : 10L;
        Page<ExtMemberUser> page = TenantContextHolder.runWithTenant(
                tenantId,
                () -> userMapper.selectPage(new Page<>(pageNum, pageSize), wrapper)
        );
        List<MemberAdminPageItemVO> records = CollectionUtils.isEmpty(page.getRecords())
                ? Collections.emptyList()
                : page.getRecords().stream().map(this::toPageItemVO).toList();
        return PageResult.of(records, page.getTotal(), pageNum, pageSize);
    }

    /**
     * 查询会员详情（遵循 ADR-0007 返回明文手机号及渠道身份列表）。
     *
     * @param id 会员主键
     * @return 详情视图
     */
    public MemberAdminDetailVO getMemberDetail(Long id) {
        long tenantId = currentTenantId();
        ExtMemberUser member = requireMember(tenantId, id);
        List<ExtMemberIdentity> identities = TenantContextHolder.runWithTenant(tenantId, () -> identityMapper.selectList(
                Wrappers.<ExtMemberIdentity>lambdaQuery()
                        .eq(ExtMemberIdentity::getTenantId, tenantId)
                        .eq(ExtMemberIdentity::getMemberId, id)
                        .orderByAsc(ExtMemberIdentity::getBoundTime)
        ));
        List<MemberIdentityDTO> identityDTOs = CollectionUtils.isEmpty(identities)
                ? Collections.emptyList()
                : identities.stream().map(RemoteMemberServiceImpl::toIdentityDTO).toList();
        return toDetailVO(member, identityDTOs);
    }

    /**
     * 编辑会员昵称与客服备注（禁止改号或改编号）。
     *
     * @param id      会员主键
     * @param request 编辑参数
     * @return 更新后详情视图
     */
    public MemberAdminDetailVO updateMember(Long id, MemberUserUpdateRequest request) {
        long tenantId = currentTenantId();
        requireMember(tenantId, id);
        String nickname = request.getNickname().trim();
        String remark = StringUtils.hasText(request.getRemark()) ? request.getRemark().trim() : null;
        TenantContextHolder.runWithTenant(tenantId, () -> userMapper.update(
                new ExtMemberUser(),
                Wrappers.<ExtMemberUser>lambdaUpdate()
                        .eq(ExtMemberUser::getTenantId, tenantId)
                        .eq(ExtMemberUser::getId, id)
                        .set(ExtMemberUser::getNickname, nickname)
                        .set(ExtMemberUser::getRemark, remark)
        ));
        return getMemberDetail(id);
    }

    /**
     * 切换会员启停状态；停用时立即强退该会员全部 {@code app} 设备会话。
     *
     * @param id      会员主键
     * @param request 状态参数
     * @return 更新后详情视图
     */
    public MemberAdminDetailVO updateMemberStatus(Long id, MemberStatusUpdateRequest request) {
        long tenantId = currentTenantId();
        requireMember(tenantId, id);
        int targetStatus = request.getStatus();
        TenantContextHolder.runWithTenant(tenantId, () -> userMapper.update(
                new ExtMemberUser(),
                Wrappers.<ExtMemberUser>lambdaUpdate()
                        .eq(ExtMemberUser::getTenantId, tenantId)
                        .eq(ExtMemberUser::getId, id)
                        .set(ExtMemberUser::getStatus, targetStatus)
        ));
        if (!CommonStatusEnum.NORMAL.getCode().equals(targetStatus)) {
            kickoutAllAppSessions(tenantId, id);
        }
        return getMemberDetail(id);
    }

    /**
     * 主动强退指定会员在全部 C 端设备上的 {@code satoken-app} 会话。
     *
     * @param id 会员主键
     */
    public void kickoutMember(Long id) {
        long tenantId = currentTenantId();
        requireMember(tenantId, id);
        kickoutAllAppSessions(tenantId, id);
    }

    private void kickoutAllAppSessions(long tenantId, long memberId) {
        String compositeLoginId = LoginHelper.buildCompositeLoginId(
                String.valueOf(tenantId),
                String.valueOf(memberId)
        );
        LoginHelper.kickoutByLoginType(SolidConstants.APP_LOGIN_TYPE, compositeLoginId);
    }

    private ExtMemberUser requireMember(long tenantId, Long id) {
        if (id == null) {
            throw new BusinessException(ExtMemberResultCode.MEMBER_NOT_FOUND);
        }
        ExtMemberUser member = TenantContextHolder.runWithTenant(tenantId, () -> userMapper.selectOne(
                Wrappers.<ExtMemberUser>lambdaQuery()
                        .eq(ExtMemberUser::getTenantId, tenantId)
                        .eq(ExtMemberUser::getId, id)
        ));
        if (member == null) {
            throw new BusinessException(ExtMemberResultCode.MEMBER_NOT_FOUND);
        }
        return member;
    }

    private MemberAdminPageItemVO toPageItemVO(ExtMemberUser user) {
        return MemberAdminPageItemVO.builder()
                .id(user.getId())
                .tenantId(user.getTenantId())
                .memberNo(user.getMemberNo())
                .nickname(user.getNickname())
                .avatarUrl(avatarUrlResolver != null ? avatarUrlResolver.resolve(user.getAvatarUrl()) : user.getAvatarUrl())
                .phone(user.getPhone())
                .gender(user.getGender())
                .status(user.getStatus())
                .registerChannel(user.getRegisterChannel())
                .lastLoginTime(user.getLastLoginTime())
                .lastLoginIp(user.getLastLoginIp())
                .remark(user.getRemark())
                .createTime(user.getCreateTime())
                .build();
    }

    private MemberAdminDetailVO toDetailVO(ExtMemberUser user, List<MemberIdentityDTO> identities) {
        return MemberAdminDetailVO.builder()
                .id(user.getId())
                .tenantId(user.getTenantId())
                .memberNo(user.getMemberNo())
                .nickname(user.getNickname())
                .avatarUrl(avatarUrlResolver != null ? avatarUrlResolver.resolve(user.getAvatarUrl()) : user.getAvatarUrl())
                .phone(user.getPhone())
                .gender(user.getGender())
                .status(user.getStatus())
                .registerChannel(user.getRegisterChannel())
                .lastLoginTime(user.getLastLoginTime())
                .lastLoginIp(user.getLastLoginIp())
                .remark(user.getRemark())
                .createTime(user.getCreateTime())
                .updateTime(user.getUpdateTime())
                .identities(identities)
                .build();
    }

    private static long currentTenantId() {
        Long tenantId = TenantContextHolder.getTenantIdAsLong();
        return tenantId != null ? tenantId : SolidConstants.PLATFORM_TENANT_ID;
    }
}
