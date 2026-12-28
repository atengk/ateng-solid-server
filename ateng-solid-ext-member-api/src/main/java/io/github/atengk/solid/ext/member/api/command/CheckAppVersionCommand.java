package io.github.atengk.solid.ext.member.api.command;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * C 端原生 App 三态版本检查跨切片远程命令对象。
 *
 * @author Ateng
 * @since 2026-12-28
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CheckAppVersionCommand implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 通用多端客户端 AppID（来源于请求头 {@code X-Client-App-Id}，可空）
     */
    private String clientAppId;

    /**
     * 通用多端客户端渠道类型（来源于请求头 {@code X-Client-Channel}，缺省按 {@code MOBILE_APP}）
     */
    private String clientChannel;

    /**
     * 历史小程序 AppID（来源于请求头 {@code X-Mp-App-Id}，可空）
     */
    private String mpAppId;

    /**
     * 请求携带的目标租户ID（来源于 {@code X-Tenant-Id}，聚合态下不参与版本归属漂移）
     */
    private String requestedTenantId;

    /**
     * 运行平台（仅允许 {@code ANDROID} / {@code IOS}）
     */
    private String platform;

    /**
     * 当前客户端正整数构建号
     */
    private Integer versionCode;
}
