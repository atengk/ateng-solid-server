package io.github.atengk.solid.ext.member.storage.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 后台编辑会员基础资料请求（仅开放昵称与客服备注，禁止改号或改编号）。
 *
 * @author Ateng
 * @since 2026-12-24
 */
@Data
public class MemberUserUpdateRequest implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 会员昵称
     */
    @NotBlank(message = "会员昵称不能为空")
    @Size(max = 64, message = "会员昵称长度不能超过 64")
    private String nickname;

    /**
     * 后台客服备注
     */
    @Size(max = 500, message = "备注长度不能超过 500")
    private String remark;
}
