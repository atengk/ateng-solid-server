package io.github.atengk.solid.ext.member.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * C 端认证切片接收的会员登录/自动建档结果传输对象（供认证切片签发 {@code satoken-app} 会话）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MemberLoginResultDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 最终落库并签发会话的租户ID
     */
    private Long tenantId;

    /**
     * 会员主键ID
     */
    private Long memberId;

    /**
     * 全局唯一会员编号
     */
    private String memberNo;

    /**
     * 会员昵称
     */
    private String nickname;

    /**
     * 会员头像访问地址
     */
    private String avatarUrl;

    /**
     * 当前会员是否已绑定手机号
     */
    private boolean phoneBound;

    /**
     * 本次登录是否新建了会员档案
     */
    private boolean newMember;

    /**
     * 会话签发设备类型标识（如 {@code MP-WEIXIN} / {@code H5} / {@code MOCK}）
     */
    private String deviceType;
}
