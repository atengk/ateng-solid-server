package io.github.atengk.solid.ext.portal.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 门户匿名商机留资提交回执视图对象（{@code POST /portal/leads}）。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PortalLeadSubmitVO {

    /**
     * 线索流水号（雪花主键；命中蜜罐时返回伪造雪花流水号，绝不落库）
     */
    private Long leadId;

    /**
     * 提交受理时间
     */
    private LocalDateTime createdAt;
}
