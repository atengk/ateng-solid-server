package io.github.atengk.solid.ext.sso.server.storage.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

/**
 * 管理台授权同意记录分页视图对象。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SsoGrantVO {

    private Long id;
    private Long tenantId;
    private Long userId;
    private String clientId;
    private String clientName;
    private String logoUrl;

    @Builder.Default
    private List<String> grantedScopes = Collections.emptyList();

    private LocalDateTime grantedTime;
}
