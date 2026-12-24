package io.github.atengk.solid.ext.member.auth.vo;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * C 端会员登录成功响应视图（令牌值排除出 {@code toString()} 防日志泄露）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MemberLoginVO {

    /**
     * 请求头令牌名称（固定为 {@code satoken-app}）
     */
    private String tokenName;

    /**
     * 访问令牌值
     */
    @ToString.Exclude
    private String tokenValue;

    /**
     * 令牌剩余绝对有效期（秒）
     */
    private Long expireIn;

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
     * 是否已绑定手机号
     */
    private boolean phoneBound;

    /**
     * 本次登录是否新建了会员档案
     */
    @JsonProperty("isNewMember")
    private boolean newMember;
}
