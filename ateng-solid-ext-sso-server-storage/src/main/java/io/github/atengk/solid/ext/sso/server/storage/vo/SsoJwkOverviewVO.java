package io.github.atengk.solid.ext.sso.server.storage.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Discovery 端点与平台 JWKS 公钥集只读总览视图对象（零私钥）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SsoJwkOverviewVO {

    private String issuer;
    private Map<String, String> endpoints;

    @Builder.Default
    private List<SsoJwkKeyItemVO> keys = Collections.emptyList();

    @Builder.Default
    private List<Map<String, Object>> publicJwks = Collections.emptyList();
}
