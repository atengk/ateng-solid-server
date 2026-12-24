package io.github.atengk.solid.ext.member.api.service;

import io.github.atengk.solid.ext.member.api.dto.MemberIdentityDTO;
import io.github.atengk.solid.ext.member.api.dto.MemberSummaryDTO;

import java.util.Collection;
import java.util.List;

/**
 * 面向下游业务扩展（如商城与支付）的 C 端会员只读远程服务契约（严禁暴露 {@code Result<T>} 或持久层实体）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
public interface RemoteMemberService {

    /**
     * 按租户与会员主键查询单个会员只读摘要。
     *
     * @param tenantId 显式定界租户ID
     * @param memberId 会员主键ID
     * @return 会员只读摘要；不存在时返回 {@code null}
     */
    MemberSummaryDTO getMemberById(Long tenantId, Long memberId);

    /**
     * 批量查询指定租户下多个会员只读摘要（避免下游列表 N+1 查询，空入参直接返回空列表）。
     *
     * @param tenantId  显式定界租户ID
     * @param memberIds 会员主键集合
     * @return 命中的会员摘要列表（严禁返回 {@code null}）
     */
    List<MemberSummaryDTO> listMembersByIds(Long tenantId, Collection<Long> memberIds);

    /**
     * 查询指定会员在特定终端渠道与应用下的唯一 OpenID（供下游微信 JSAPI 支付等场景使用）。
     *
     * @param tenantId    显式定界租户ID
     * @param memberId    会员主键ID
     * @param channelType 渠道类型（如 {@code WECHAT_MP}）
     * @param appId       外部客户端 AppID
     * @return 绑定的 OpenID；未绑定时返回 {@code null}
     */
    String findMemberOpenId(Long tenantId, Long memberId, String channelType, String appId);

    /**
     * 查询指定会员在租户下的全部外部渠道身份绑定记录。
     *
     * @param tenantId 显式定界租户ID
     * @param memberId 会员主键ID
     * @return 渠道身份绑定列表（严禁返回 {@code null}）
     */
    List<MemberIdentityDTO> listMemberIdentities(Long tenantId, Long memberId);
}
