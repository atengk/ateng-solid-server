package io.github.atengk.solid.ext.portal.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 门户管理端留资线索完整详情视图对象（遵循 ADR-0007 保留明文手机/邮箱与完整不可篡改跟进时间线）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalLeadDetailVO {

    private Long id;
    private String leadType;
    private Long productEntryId;
    private String productSlug;
    private String contactName;
    private String companyName;
    private String phone;
    private String email;
    private String requirement;
    private String sourcePage;
    private String sourceLocale;
    private String utmSource;
    private String utmMedium;
    private String utmCampaign;
    private String clientIp;
    private String status;
    private Long assigneeUserId;
    private String assigneeName;
    private LocalDateTime lastFollowTime;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    private List<PortalLeadLogVO> logs;
}
