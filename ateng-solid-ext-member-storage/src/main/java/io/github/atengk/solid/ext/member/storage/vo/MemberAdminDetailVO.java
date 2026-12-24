package io.github.atengk.solid.ext.member.storage.vo;

import io.github.atengk.solid.ext.member.api.dto.MemberIdentityDTO;
import lombok.Builder;
import lombok.Value;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 后台会员详情视图对象（遵循 ADR-0007 返回明文手机号便于客服核验，并附带已绑定渠道身份列表）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Value
@Builder
public class MemberAdminDetailVO {

    Long id;
    Long tenantId;
    String memberNo;
    String nickname;
    String avatarUrl;
    String phone;
    Integer gender;
    Integer status;
    String registerChannel;
    LocalDateTime lastLoginTime;
    String lastLoginIp;
    String remark;
    LocalDateTime createTime;
    LocalDateTime updateTime;
    List<MemberIdentityDTO> identities;
}
