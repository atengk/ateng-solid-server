package io.github.atengk.solid.ext.member.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * C 端会员只读摘要数据传输对象（供下游业务扩展跨模块/跨服务消费，严禁暴露内部密钥或实体）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MemberSummaryDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 会员主键ID
     */
    private Long memberId;

    /**
     * 所属租户主键ID
     */
    private Long tenantId;

    /**
     * 全局唯一会员编号
     */
    private String memberNo;

    /**
     * 会员昵称
     */
    private String nickname;

    /**
     * 会员头像访问地址或对象键
     */
    private String avatarUrl;

    /**
     * 会员手机号（日志序列化排除以防明文泄露）
     */
    @ToString.Exclude
    private String phone;

    /**
     * 性别（0男 1女 2未知）
     */
    private Integer gender;

    /**
     * 账号状态（0正常 1停用）
     */
    private Integer status;

    /**
     * 注册渠道（WECHAT_MP / SMS / MOCK）
     */
    private String registerChannel;

    /**
     * 最近一次登录时间
     */
    private LocalDateTime lastLoginTime;
}
