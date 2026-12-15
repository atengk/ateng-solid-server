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
 * 跨模块收件人选择器使用的部门树轻量选项数据传输对象（零敏感联系字段）。
 *
 * @author Ateng
 * @since 2026-12-05
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RecipientDeptOptionDTO implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 部门主键
     */
    private Long id;

    /**
     * 上级部门主键（顶级为 0）
     */
    private Long parentId;

    /**
     * 部门名称
     */
    private String deptName;

    /**
     * 显示排序
     */
    private Integer sort;

    /**
     * 部门负责人用户主键（可为空）
     */
    private Long leaderUserId;

    /**
     * 子部门选项集合（无子节点时返回空集合）
     */
    @Builder.Default
    private List<RecipientDeptOptionDTO> children = Collections.emptyList();
}
