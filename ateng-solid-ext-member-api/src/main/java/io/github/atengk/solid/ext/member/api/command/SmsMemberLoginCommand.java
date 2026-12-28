package io.github.atengk.solid.ext.member.api.command;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * C 端短信验证码已核销后的会员登录或自动注册远程命令对象（手机号排除出 {@code toString()}）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SmsMemberLoginCommand implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 请求携带的目标租户ID（来源于 {@code X-Tenant-Id}，可空）
     */
    private String requestedTenantId;

    /**
     * 通用多端客户端 AppID（来源于请求头 {@code X-Client-App-Id}，可空）
     */
    private String clientAppId;

    /**
     * 通用多端客户端渠道类型（来源于请求头 {@code X-Client-Channel}，缺省按 {@code MOBILE_APP}）
     */
    private String clientChannel;

    /**
     * 经短信验证码核销通过后的归一化手机号
     */
    @ToString.Exclude
    private String phone;

    /**
     * 客户端设备类型（如 {@code H5} / {@code MP-WEIXIN}）
     */
    private String deviceType;

    /**
     * 发起请求的客户端来源 IP（可空）
     */
    private String clientIp;
}
