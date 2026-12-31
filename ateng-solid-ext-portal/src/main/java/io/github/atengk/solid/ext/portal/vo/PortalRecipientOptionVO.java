package io.github.atengk.solid.ext.portal.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 门户留资通知接收人与跟进人受控在职员工下拉选项视图对象（严禁暴露手机号与邮箱）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalRecipientOptionVO {

    private Long userId;
    private String username;
    private String nickname;
    private Long deptId;
    private String deptName;
}
