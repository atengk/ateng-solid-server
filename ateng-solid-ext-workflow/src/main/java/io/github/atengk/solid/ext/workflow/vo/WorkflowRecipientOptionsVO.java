package io.github.atengk.solid.ext.workflow.vo;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.List;

/**
 * 工作流统一选人非敏感选项聚合视图对象（含部门负责人、角色与关键字检索在职人员，零手机号/邮箱）。
 *
 * @author Ateng
 * @since 2026-12-15
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowRecipientOptionsVO {

    /**
     * 当前工作租户启用的部门树（携带 {@code leaderUserId}）
     */
    @Builder.Default
    private List<DeptOptionVO> departments = Collections.emptyList();

    /**
     * 当前工作租户启用的角色列表
     */
    @Builder.Default
    private List<RoleOptionVO> roles = Collections.emptyList();

    /**
     * 匹配关键字的在职成员候选列表（上限受控）
     */
    @Builder.Default
    private List<UserOptionVO> users = Collections.emptyList();

    /**
     * 部门树选项节点。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class DeptOptionVO {

        @JsonSerialize(using = ToStringSerializer.class)
        private Long id;

        @JsonSerialize(using = ToStringSerializer.class)
        private Long parentId;

        private String deptName;

        private Integer sort;

        @JsonSerialize(using = ToStringSerializer.class)
        private Long leaderUserId;

        @Builder.Default
        private List<DeptOptionVO> children = Collections.emptyList();
    }

    /**
     * 角色选项节点。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RoleOptionVO {

        @JsonSerialize(using = ToStringSerializer.class)
        private Long id;

        private String roleName;

        private String roleKey;

        private Integer sort;
    }

    /**
     * 脱敏在职人员选项节点（无手机号、邮箱等隐私 PII）。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class UserOptionVO {

        @JsonSerialize(using = ToStringSerializer.class)
        private Long userId;

        private String username;

        private String nickname;

        @JsonSerialize(using = ToStringSerializer.class)
        private Long deptId;

        private String deptName;
    }
}
