package io.github.atengk.solid.ext.workflow.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Collections;
import java.util.List;

/**
 * 个人常用审批语查询聚合视图（同时返回系统只读内置默认短语与个人自定义短语列表）。
 *
 * @author Ateng
 * @since 2026-12-30
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorkflowApprovalPhraseListVO {

    /**
     * 系统内置只读默认审批短语列表
     */
    @Builder.Default
    private List<String> builtInPhrases = Collections.emptyList();

    /**
     * 当前用户维护的个人常用审批语列表（按 sort ASC, id ASC 排列，空时返回空列表）
     */
    @Builder.Default
    private List<WorkflowApprovalPhraseVO> customPhrases = Collections.emptyList();
}
