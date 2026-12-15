package io.github.atengk.solid.ext.sso.server.auth.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 两阶段授权同意桥接探测/推进请求参数。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
public class SsoAuthorizeInspectRequest {

    /**
     * 临时授权请求句柄（{@code req1} 或刷新幂等重查的 {@code req2}）
     */
    @NotBlank(message = "authReqId 不能为空")
    private String authReqId;
}
