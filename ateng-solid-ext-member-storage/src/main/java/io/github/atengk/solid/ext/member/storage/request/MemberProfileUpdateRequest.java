package io.github.atengk.solid.ext.member.storage.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * C 端会员自助修改个人资料请求载荷。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
public class MemberProfileUpdateRequest {

    /**
     * 可选会员昵称（1~64 字符）
     */
    @Size(min = 1, max = 64, message = "昵称长度须在 1 到 64 个字符之间")
    private String nickname;

    /**
     * 可选性别（0男 1女 2未知）
     */
    @Min(value = 0, message = "性别取值非法")
    @Max(value = 2, message = "性别取值非法")
    private Integer gender;

    /**
     * 可选头像地址（仅允许本系统对象键或 HTTPS 直链）
     */
    @Size(max = 512, message = "头像地址长度不能超过 512 字符")
    private String avatarUrl;
}
