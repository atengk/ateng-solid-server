package io.github.atengk.solid.system.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.Collections;
import java.util.List;

/**
 * 全员只读在职同事卡片跨模块数据传输对象（{@code phone} 与 {@code email} 已在系统服务实现边界完成强制脱敏，零明文 PII 流出）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ColleagueCardDTO implements Serializable {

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
     * 经服务端动态解析后的头像预览链接（无头像时为空）
     */
    private String avatar;

    /**
     * 性别字典值（0=男，1=女，2=未知）
     */
    private String gender;

    /**
     * 所属部门主键（允许为空）
     */
    private Long deptId;

    /**
     * 所属部门名称（无部门或未解析时可为空）
     */
    private String deptName;

    /**
     * 关联的启用态岗位名称有序列表（无岗位时保底为空集合）
     */
    @Builder.Default
    private List<String> postNames = Collections.emptyList();

    /**
     * 已脱敏展示手机号（如 {@code 138****8001}，未设置时为空）
     */
    private String phone;

    /**
     * 已脱敏展示电子邮箱（如 {@code a****@example.com}，未设置时为空）
     */
    private String email;
}
