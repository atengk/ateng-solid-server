package io.github.atengk.solid.ext.member.storage.vo;

import io.github.atengk.boot.core.annotation.FieldSensitive;
import io.github.atengk.boot.core.enums.SensitiveType;
import lombok.Builder;
import lombok.Value;

import java.time.LocalDateTime;

/**
 * 后台会员分页列表视图对象（手机号经 {@link FieldSensitive} 出界动态脱敏）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Value
@Builder
public class MemberAdminPageItemVO {

    Long id;
    Long tenantId;
    String memberNo;
    String nickname;
    String avatarUrl;

    @FieldSensitive(SensitiveType.MOBILE_PHONE)
    String phone;

    Integer gender;
    Integer status;
    String registerChannel;
    LocalDateTime lastLoginTime;
    String lastLoginIp;
    String remark;
    LocalDateTime createTime;
}
