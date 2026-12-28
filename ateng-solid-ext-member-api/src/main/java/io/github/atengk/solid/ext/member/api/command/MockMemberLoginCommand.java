package io.github.atengk.solid.ext.member.api.command;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;

/**
 * 仅限非生产联调与自动化演示的 C 端模拟登录远程命令对象。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MockMemberLoginCommand implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 请求携带的目标租户ID（来源于 {@code X-Tenant-Id}，可空）
     */
    private String requestedTenantId;

    /**
     * 可选终端小程序 AppID（来源于 {@code X-Mp-App-Id} 或请求体 {@code appId}）
     */
    private String mpAppId;

    /**
     * 通用多端客户端 AppID（来源于请求头 {@code X-Client-App-Id}，可空）
     */
    private String clientAppId;

    /**
     * 通用多端客户端渠道类型（来源于请求头 {@code X-Client-Channel}，缺省按 {@code MOBILE_APP}）
     */
    private String clientChannel;

    /**
     * 可选模拟手机号（缺省由服务端填确定性演示值）
     */
    @ToString.Exclude
    private String phone;

    /**
     * 可选模拟昵称
     */
    private String nickname;

    /**
     * 可选模拟渠道 OpenID
     */
    private String openId;

    /**
     * 客户端设备类型（缺省由存储切片回退 {@code MOCK}）
     */
    private String deviceType;

    /**
     * 发起请求的客户端来源 IP（可空）
     */
    private String clientIp;
}
