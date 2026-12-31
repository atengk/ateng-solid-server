package io.github.atengk.solid.ext.portal.vo;

import io.github.atengk.boot.core.annotation.FieldSensitive;
import io.github.atengk.boot.core.enums.SensitiveType;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 门户管理端留资线索分页列表项视图对象（联系电话与企业邮箱出界经 {@link FieldSensitive} 动态脱敏）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalLeadPageItemVO {

    private Long id;
    private String leadType;
    private Long productEntryId;
    private String productSlug;
    private String contactName;
    private String companyName;

    /**
     * 联系电话（列表出界自动脱敏）
     */
    @FieldSensitive(SensitiveType.MOBILE_PHONE)
    private String phone;

    /**
     * 企业邮箱（列表出界自动脱敏）
     */
    @FieldSensitive(SensitiveType.EMAIL)
    private String email;

    private String sourcePage;
    private String sourceLocale;
    private String status;
    private Long assigneeUserId;
    private String assigneeName;
    private LocalDateTime lastFollowTime;
    private LocalDateTime createTime;
}
