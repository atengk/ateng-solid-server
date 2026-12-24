package io.github.atengk.solid.ext.member.storage.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * C 端会员个人资料响应视图（仅返回脱敏手机号 {@code phoneMasked} 与 {@code phoneBound}，严禁回传明文手机号）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MemberProfileVO {

    private Long memberId;
    private String memberNo;
    private String nickname;
    private String avatarUrl;
    private Integer gender;
    private String phoneMasked;
    private boolean phoneBound;
    private String registerChannel;
    private LocalDateTime createTime;
}
