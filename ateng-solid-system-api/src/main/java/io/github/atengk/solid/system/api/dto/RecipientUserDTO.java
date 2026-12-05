package io.github.atengk.solid.system.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 跨模块收件人选择器与回执展示使用的非敏感用户轻量摘要数据传输对象（不含手机号、邮箱等联系信息）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RecipientUserDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 用户主键
     */
    private Long userId;

    /**
     * 登录账号
     */
    private String username;

    /**
     * 用户昵称
     */
    private String nickname;

    /**
     * 所属部门主键（允许为空）
     */
    private Long deptId;

    /**
     * 所属部门名称（无部门或未解析时可为空）
     */
    private String deptName;
}
