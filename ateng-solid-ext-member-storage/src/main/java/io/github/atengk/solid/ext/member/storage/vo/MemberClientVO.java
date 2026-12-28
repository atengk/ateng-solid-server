package io.github.atengk.solid.ext.member.storage.vo;

import lombok.Builder;
import lombok.Value;

import java.time.LocalDateTime;

/**
 * 后台终端应用分页与详情视图对象（仅暴露不可逆 {@code secretMasked} 掩码，严禁携带密文或明文密钥）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Value
@Builder
public class MemberClientVO {

    Long id;
    Long tenantId;
    String channelType;
    String clientName;
    String appId;
    String publicConfigJson;
    String appleTeamId;
    String appleKeyId;
    String secretMasked;
    Integer platformShared;
    Integer isDefault;
    Integer status;
    String remark;
    LocalDateTime createTime;
    LocalDateTime updateTime;
}
