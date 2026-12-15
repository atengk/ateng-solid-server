package io.github.atengk.solid.ext.sso.server.storage.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

/**
 * 个人中心「已授权应用」自助查看视图对象。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SsoPersonalGrantVO {

    private Long id;
    private String clientId;
    private String clientName;
    private String logoUrl;
    private String description;

    @Builder.Default
    private List<String> grantedScopes = Collections.emptyList();

    private LocalDateTime grantedTime;
}
