package io.github.atengk.solid.ext.portal.request;

import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/**
 * 门户管理端商机留资跟进状态流转、指派跟进人与只追加跟进备注请求参数。
 *
 * @author Ateng
 * @since 2026-12-31
 */
@Getter
@Setter
public class PortalLeadFollowRequest {

    /**
     * 可选目标跟进状态（{@code NEW}/{@code FOLLOWING}/{@code CONVERTED}/{@code INVALID}）
     */
    private String status;

    /**
     * 可选新指派跟进人用户主键（必须属于当前租户且在职正常，否则抛 {@code 131017}）
     */
    private Long assigneeUserId;

    /**
     * 可选跟进说明备注（只追加写入不可修改删除的审计日志表）
     */
    @Size(max = 1000, message = "跟进说明长度不能超过 1000 个字符")
    private String content;
}
