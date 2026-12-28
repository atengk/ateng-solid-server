package io.github.atengk.solid.ext.member.api.command;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 解析 C 端启动引导配置的跨切片远程命令对象。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ResolveMemberBootConfigCommand implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 终端小程序 AppID（来源于请求头 {@code X-Mp-App-Id} 或 query {@code appId}，可空）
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
     * 请求携带的目标租户ID（来源于请求头 {@code X-Tenant-Id}，可空）
     */
    private String requestedTenantId;
}
