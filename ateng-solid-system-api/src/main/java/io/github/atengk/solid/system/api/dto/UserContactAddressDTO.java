package io.github.atengk.solid.system.api.dto;

import java.io.Serial;
import java.io.Serializable;

/**
 * 内部后台消息投递专用的用户联系地址解析结果（严禁透传至前端管理列表或序列化日志打印明文）。
 *
 * @param userId   用户主键
 * @param username 登录账号
 * @param nickname 用户昵称
 * @param phone    内存解密后的真实手机号码（为空表示未绑定）
 * @param email    内存解密后的真实电子邮箱（为空表示未绑定）
 * @author Ateng
 * @since 2026-12-13
 */
public record UserContactAddressDTO(
        Long userId,
        String username,
        String nickname,
        String phone,
        String email
) implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Override
    public String toString() {
        return "UserContactAddressDTO[userId=" + userId
                + ", username=" + username
                + ", hasPhone=" + (phone != null && !phone.isBlank())
                + ", hasEmail=" + (email != null && !email.isBlank()) + "]";
    }
}
